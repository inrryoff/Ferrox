use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression;
use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::jstring;
use jni::JNIEnv;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, BTreeSet};
use std::fs::{self, File, OpenOptions};
use std::io::{self, BufReader, Cursor, Read, Write};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Component, Path, PathBuf};
use std::process::Command;
use std::time::Duration;
use tar::{Archive, Builder, EntryType};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

const MAX_ARCHIVE_BYTES: u64 = 48 * 1024 * 1024;
const MAX_READ_BYTES: usize = 256 * 1024;
const MAX_TOOL_ROUNDS: usize = 6;

fn jstr_to_string(env: &mut JNIEnv, input: JString) -> String {
    env.get_string(&input)
        .map(|s| s.into())
        .unwrap_or_default()
}

fn string_to_jstr(env: &mut JNIEnv, output: String) -> jstring {
    env.new_string(output)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

fn normalize_relative(base_rel: &str, raw: &str) -> Result<PathBuf, String> {
    let cleaned = raw.trim().replace('\\', "/");
    if cleaned.starts_with('/') {
        return Err("Caminhos absolutos nao sao permitidos neste comando.".to_string());
    }
    let mut out = PathBuf::new();
    for seg in base_rel.split('/') {
        if !seg.is_empty() && seg != "." {
            out.push(seg);
        }
    }
    for comp in Path::new(&cleaned).components() {
        match comp {
            Component::CurDir => {}
            Component::Normal(seg) => out.push(seg),
            Component::ParentDir => {
                if !out.pop() {
                    return Err("Acesso fora do workspace bloqueado.".to_string());
                }
            }
            _ => return Err("Caminho invalido.".to_string()),
        }
    }
    Ok(out)
}

fn path_to_rel_string(p: &Path) -> String {
    p.components()
        .filter_map(|c| match c {
            Component::Normal(s) => s.to_str().map(|x| x.to_string()),
            _ => None,
        })
        .collect::<Vec<_>>()
        .join("/")
}

fn resolve_confined(
    root: &Path,
    base_rel: &str,
    raw: &str,
    must_exist: bool,
) -> Result<(PathBuf, PathBuf), String> {
    let rel = normalize_relative(base_rel, raw)?;
    let joined = if rel.as_os_str().is_empty() {
        root.to_path_buf()
    } else {
        root.join(&rel)
    };

    if let Ok(meta) = fs::symlink_metadata(&joined) {
        if meta.file_type().is_symlink() {
            return Err("Links simbolicos nao sao permitidos por seguranca.".to_string());
        }
    }

    if must_exist && !joined.exists() {
        return Err(format!("Arquivo ou pasta nao encontrado: {raw}"));
    }

    let root_canon = fs::canonicalize(root).unwrap_or_else(|_| root.to_path_buf());
    if joined.exists() {
        let real = fs::canonicalize(&joined).map_err(|e| e.to_string())?;
        if real != root_canon && !real.starts_with(&root_canon) {
            return Err("Acesso fora do workspace bloqueado.".to_string());
        }
        return Ok((real, rel));
    }

    let mut ancestor = joined.parent();
    while let Some(anc) = ancestor {
        if anc.exists() {
            let real_anc = fs::canonicalize(anc).map_err(|e| e.to_string())?;
            if real_anc != root_canon && !real_anc.starts_with(&root_canon) {
                return Err("Acesso fora do workspace bloqueado.".to_string());
            }
            break;
        }
        ancestor = anc.parent();
    }

    Ok((joined, rel))
}

fn parse_env(env_json: &str) -> BTreeMap<String, String> {
    serde_json::from_str::<BTreeMap<String, String>>(env_json).unwrap_or_default()
}

fn tokenize_with_ops(line: &str) -> Vec<String> {
    let mut tokens = Vec::new();
    let mut current = String::new();
    let mut quote: Option<char> = None;
    let chars: Vec<char> = line.chars().collect();
    let mut i = 0;

    while i < chars.len() {
        let ch = chars[i];
        if let Some(q) = quote {
            if ch == q {
                quote = None;
            } else {
                current.push(ch);
            }
        } else if ch == '"' || ch == '\'' {
            quote = Some(ch);
        } else if ch == '\\' && i + 1 < chars.len() {
            i += 1;
            current.push(chars[i]);
        } else if ch == '&' && i + 1 < chars.len() && chars[i + 1] == '&' {
            if !current.is_empty() {
                tokens.push(std::mem::take(&mut current));
            }
            tokens.push("&&".to_string());
            i += 1;
        } else if ch == '>' && i + 1 < chars.len() && chars[i + 1] == '>' {
            if !current.is_empty() {
                tokens.push(std::mem::take(&mut current));
            }
            tokens.push(">>".to_string());
            i += 1;
        } else if ch == ';' || ch == '>' {
            if !current.is_empty() {
                tokens.push(std::mem::take(&mut current));
            }
            tokens.push(ch.to_string());
        } else if ch.is_whitespace() {
            if !current.is_empty() {
                tokens.push(std::mem::take(&mut current));
            }
        } else {
            current.push(ch);
        }
        i += 1;
    }
    if !current.is_empty() {
        tokens.push(current);
    }
    tokens
}

fn glob_match(pattern: &str, text: &str) -> bool {
    let p: Vec<char> = pattern.chars().collect();
    let t: Vec<char> = text.chars().collect();
    let (mut pi, mut ti) = (0usize, 0usize);
    let mut star: Option<usize> = None;
    let mut match_idx = 0usize;

    while ti < t.len() {
        if pi < p.len() && (p[pi] == '?' || p[pi] == t[ti]) {
            pi += 1;
            ti += 1;
        } else if pi < p.len() && p[pi] == '*' {
            star = Some(pi);
            pi += 1;
            match_idx = ti;
        } else if let Some(s) = star {
            pi = s + 1;
            match_idx += 1;
            ti = match_idx;
        } else {
            return false;
        }
    }
    while pi < p.len() && p[pi] == '*' {
        pi += 1;
    }
    pi == p.len()
}

fn expand_glob_arg(root: &Path, cwd_rel: &str, arg: &str) -> Vec<String> {
    if !arg.contains('*') && !arg.contains('?') {
        return vec![arg.to_string()];
    }
    let cleaned = arg.replace('\\', "/");
    let (dir_part, pat_part) = match cleaned.rfind('/') {
        Some(idx) => (&cleaned[..idx], &cleaned[idx + 1..]),
        None => ("", cleaned.as_str()),
    };
    let Ok((dir_abs, _)) = resolve_confined(root, cwd_rel, dir_part, true) else {
        return vec![arg.to_string()];
    };
    if !dir_abs.is_dir() {
        return vec![arg.to_string()];
    }
    let Ok(rd) = fs::read_dir(&dir_abs) else {
        return vec![arg.to_string()];
    };
    let mut matches: Vec<String> = rd
        .filter_map(|e| e.ok())
        .filter_map(|e| e.file_name().into_string().ok())
        .filter(|name| (!name.starts_with('.') || pat_part.starts_with('.')) && glob_match(pat_part, name))
        .map(|name| {
            if dir_part.is_empty() {
                name
            } else {
                format!("{dir_part}/{name}")
            }
        })
        .collect();
    matches.sort();
    if matches.is_empty() {
        vec![arg.to_string()]
    } else {
        matches
    }
}

fn collect_files_recursive(
    root: &Path,
    abs: &Path,
    out: &mut Vec<(String, PathBuf)>,
    skip_dot_dirs: bool,
) {
    if out.len() >= 1500 {
        return;
    }
    let Ok(meta) = fs::symlink_metadata(abs) else {
        return;
    };
    if meta.file_type().is_symlink() {
        return;
    }
    if meta.is_dir() {
        if let Ok(entries) = fs::read_dir(abs) {
            let mut children: Vec<PathBuf> = entries.filter_map(|e| e.ok().map(|x| x.path())).collect();
            children.sort();
            for child in children {
                if let Some(name) = child.file_name().and_then(|s| s.to_str()) {
                    if skip_dot_dirs && name.starts_with('.') {
                        continue;
                    }
                }
                collect_files_recursive(root, &child, out, skip_dot_dirs);
            }
        }
    } else if meta.is_file() {
        if let Ok(rel) = abs.strip_prefix(root) {
            let rel_str = rel.to_string_lossy().replace('\\', "/");
            out.push((rel_str, abs.to_path_buf()));
        }
    }
}

fn safe_dest_join(dest_root: &Path, entry_path: &str) -> Result<PathBuf, String> {
    let cleaned = entry_path.trim().replace('\\', "/");
    let mut rel = PathBuf::new();
    for comp in Path::new(&cleaned).components() {
        match comp {
            Component::CurDir | Component::RootDir => {}
            Component::Normal(seg) => rel.push(seg),
            Component::ParentDir => return Err(format!("Caminho suspeito bloqueado: {entry_path}")),
            _ => return Err("Entrada invalida no arquivo.".to_string()),
        }
    }
    if rel.as_os_str().is_empty() {
        return Err("Nome de entrada vazio.".to_string());
    }
    Ok(dest_root.join(rel))
}

// =========================================================================
// Termux APT ($PREFIX) Package Manager in pure Rust (deb = ar + data.tar.*)
// =========================================================================

fn termux_arch() -> &'static str {
    if cfg!(target_arch = "aarch64") {
        "aarch64"
    } else {
        "arm"
    }
}

#[derive(Clone, Default)]
struct AptPkgMeta {
    name: String,
    version: String,
    arch: String,
    filename: String,
    sha256: String,
    depends: String,
    description: String,
    size_bytes: u64,
}

fn parse_apt_packages_index(raw: &str) -> Vec<AptPkgMeta> {
    let mut list = Vec::new();
    let mut cur = AptPkgMeta::default();

    for line in raw.lines() {
        if line.trim().is_empty() {
            if !cur.name.is_empty() && !cur.filename.is_empty() {
                list.push(std::mem::take(&mut cur));
            } else {
                cur = AptPkgMeta::default();
            }
            continue;
        }
        if let Some(v) = line.strip_prefix("Package:") {
            cur.name = v.trim().to_string();
        } else if let Some(v) = line.strip_prefix("Version:") {
            cur.version = v.trim().to_string();
        } else if let Some(v) = line.strip_prefix("Architecture:") {
            cur.arch = v.trim().to_string();
        } else if let Some(v) = line.strip_prefix("Filename:") {
            cur.filename = v.trim().to_string();
        } else if let Some(v) = line.strip_prefix("SHA256:") {
            cur.sha256 = v.trim().to_lowercase();
        } else if let Some(v) = line.strip_prefix("Depends:") {
            cur.depends = v.trim().to_string();
        } else if let Some(v) = line.strip_prefix("Size:") {
            cur.size_bytes = v.trim().parse::<u64>().unwrap_or(0);
        } else if let Some(v) = line.strip_prefix("Description:") {
            cur.description = v.trim().to_string();
        }
    }
    if !cur.name.is_empty() && !cur.filename.is_empty() {
        list.push(cur);
    }
    list
}

fn load_cached_packages(prefix: &Path) -> Result<Vec<AptPkgMeta>, String> {
    let idx_path = prefix.join("var/lib/apt/lists/Packages");
    if !idx_path.exists() {
        return Err("Indice APT vazio. Rode `pkg update` primeiro.".to_string());
    }
    let txt = fs::read_to_string(&idx_path).map_err(|e| e.to_string())?;
    Ok(parse_apt_packages_index(&txt))
}

fn termux_pkg_update(prefix: &Path) -> Result<String, String> {
    let arch = termux_arch();
    let lists_dir = prefix.join("var/lib/apt/lists");
    fs::create_dir_all(&lists_dir).map_err(|e| e.to_string())?;

    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(20))
        .timeout_read(Duration::from_secs(60))
        .build();

    let gz_url = format!(
        "https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-{arch}/Packages.gz"
    );
    let plain_url = format!(
        "https://packages.termux.dev/apt/termux-main/dists/stable/main/binary-{arch}/Packages"
    );

    let text = match agent.get(&gz_url).call() {
        Ok(resp) => {
            let mut gz_bytes = Vec::new();
            resp.into_reader()
                .take(MAX_ARCHIVE_BYTES)
                .read_to_end(&mut gz_bytes)
                .map_err(|e| format!("Falha ao baixar Packages.gz: {e}"))?;
            let mut dec = GzDecoder::new(&gz_bytes[..]);
            let mut out = String::new();
            dec.read_to_string(&mut out)
                .map_err(|e| format!("Falha ao descompactar Packages.gz: {e}"))?;
            out
        }
        Err(_) => {
            let resp = agent.get(&plain_url).call().map_err(|e| {
                format!("Sem conexao com packages.termux.dev ({e}). Verifique a internet.")
            })?;
            let mut out = String::new();
            resp.into_reader()
                .take(MAX_ARCHIVE_BYTES)
                .read_to_string(&mut out)
                .map_err(|e| format!("Falha ao ler indice Packages: {e}"))?;
            out
        }
    };

    let count = parse_apt_packages_index(&text).len();
    fs::write(lists_dir.join("Packages"), &text).map_err(|e| e.to_string())?;
    Ok(format!(
        "Repositorio Termux ({arch}) atualizado: {count} pacotes indexados em $PREFIX/var/lib/apt/lists."
    ))
}

fn unpack_deb_into_prefix(deb_bytes: &[u8], prefix: &Path) -> Result<(Vec<String>, usize), String> {
    if deb_bytes.len() < 8 || &deb_bytes[0..8] != b"!<arch>\n" {
        return Err("Arquivo .deb invalido (cabecalho ar ausente).".to_string());
    }

    let mut pos = 8usize;
    let mut data_name = String::new();
    let mut data_slice: Option<&[u8]> = None;

    while pos + 60 <= deb_bytes.len() {
        let hdr = &deb_bytes[pos..pos + 60];
        let name_raw = std::str::from_utf8(&hdr[0..16]).unwrap_or("").trim();
        let size_raw = std::str::from_utf8(&hdr[48..58]).unwrap_or("").trim();
        let size = size_raw.parse::<usize>().unwrap_or(0);
        pos += 60;
        if pos + size > deb_bytes.len() {
            break;
        }
        let clean_name = name_raw.trim_end_matches('/');
        if clean_name.starts_with("data.tar") {
            data_name = clean_name.to_string();
            data_slice = Some(&deb_bytes[pos..pos + size]);
            break;
        }
        pos += size;
        if size % 2 == 1 {
            pos += 1;
        }
    }

    let payload = data_slice.ok_or_else(|| "Conteudo data.tar.* nao encontrado no .deb.".to_string())?;
    let mut tar_bytes = Vec::new();
    if data_name.ends_with(".xz") {
        let mut cursor = Cursor::new(payload);
        lzma_rs::xz_decompress(&mut cursor, &mut tar_bytes)
            .map_err(|e| format!("Falha ao descompactar data.tar.xz: {e}"))?;
    } else if data_name.ends_with(".gz") {
        let mut dec = GzDecoder::new(payload);
        dec.take(MAX_ARCHIVE_BYTES)
            .read_to_end(&mut tar_bytes)
            .map_err(|e| format!("Falha ao descompactar data.tar.gz: {e}"))?;
    } else if data_name == "data.tar" {
        tar_bytes.extend_from_slice(payload);
    } else {
        return Err(format!("Formato de compressao nao suportado no .deb: {data_name}"));
    }

    let mut archive = Archive::new(Cursor::new(tar_bytes));
    let mut installed_files = Vec::new();
    let mut elf_bins = 0usize;
    let mut total_unpacked = 0u64;

    let entries = archive.entries().map_err(|e| e.to_string())?;
    for entry in entries {
        let mut e = entry.map_err(|e| e.to_string())?;
        let etype = e.header().entry_type();
        if etype.is_symlink() || etype.is_hard_link() {
            continue;
        }
        let raw_p = e.path().map_err(|err| err.to_string())?.to_string_lossy().replace('\\', "/");
        let stripped = raw_p
            .trim_start_matches("./")
            .trim_start_matches('/')
            .trim_start_matches("data/data/com.termux/files/usr/")
            .trim_start_matches("data/data/com.termux/files/usr")
            .to_string();
        if stripped.is_empty() {
            continue;
        }

        let dst = safe_dest_join(prefix, &stripped)?;
        if etype.is_dir() {
            fs::create_dir_all(&dst).map_err(|err| err.to_string())?;
        } else if etype == EntryType::Regular {
            total_unpacked = total_unpacked.saturating_add(e.size());
            if total_unpacked > MAX_ARCHIVE_BYTES {
                return Err("Pacote excede o limite de seguranca (48 MB).".to_string());
            }
            if let Some(parent) = dst.parent() {
                fs::create_dir_all(parent).map_err(|err| err.to_string())?;
            }
            let mut buf = Vec::new();
            e.take(MAX_ARCHIVE_BYTES).read_to_end(&mut buf).map_err(|err| err.to_string())?;
            if buf.starts_with(b"\x7fELF") && stripped.starts_with("bin/") {
                elf_bins += 1;
            }
            fs::write(&dst, &buf).map_err(|err| err.to_string())?;
            installed_files.push(stripped);
        }
    }

    Ok((installed_files, elf_bins))
}

fn read_dpkg_status(prefix: &Path) -> BTreeMap<String, Value> {
    let p = prefix.join("var/lib/dpkg/status.json");
    if let Ok(txt) = fs::read_to_string(p) {
        if let Ok(map) = serde_json::from_str::<BTreeMap<String, Value>>(&txt) {
            return map;
        }
    }
    BTreeMap::new()
}

fn write_dpkg_status(prefix: &Path, map: &BTreeMap<String, Value>) -> Result<(), String> {
    let dir = prefix.join("var/lib/dpkg");
    fs::create_dir_all(&dir).map_err(|e| e.to_string())?;
    let body = serde_json::to_string_pretty(map).map_err(|e| e.to_string())?;
    fs::write(dir.join("status.json"), body).map_err(|e| e.to_string())
}

fn run_pkg_command(prefix: &Path, args: &[String]) -> (bool, String) {
    let sub = args.first().map(|s| s.as_str()).unwrap_or("help");
    match sub {
        "help" | "-h" | "--help" => (
            true,
            [
                "Gerenciador Termux APT ($PREFIX):",
                "  pkg update                 Atualiza indice de packages.termux.dev",
                "  pkg search <termo>         Busca pacotes no indice",
                "  pkg show <pacote>          Mostra versao, SHA256 e descricao",
                "  pkg install <pacote>       Baixa, valida SHA256 e extrai em $PREFIX",
                "  pkg list-installed         Lista pacotes instalados no $PREFIX",
                "  pkg remove <pacote>        Remove arquivos do pacote em $PREFIX",
            ]
            .join("\n"),
        ),
        "update" => match termux_pkg_update(prefix) {
            Ok(msg) => (true, msg),
            Err(e) => (false, e),
        },
        "search" => {
            let q = args.get(1).map(|s| s.to_lowercase()).unwrap_or_default();
            if q.is_empty() {
                return (false, "Uso: pkg search <termo>".to_string());
            }
            match load_cached_packages(prefix) {
                Ok(list) => {
                    let hits: Vec<String> = list
                        .into_iter()
                        .filter(|p| {
                            p.name.to_lowercase().contains(&q)
                                || p.description.to_lowercase().contains(&q)
                        })
                        .take(30)
                        .map(|p| format!("{} ({}) - {}", p.name, p.version, p.description))
                        .collect();
                    if hits.is_empty() {
                        (true, format!("Nenhum pacote encontrado para '{q}'."))
                    } else {
                        (true, hits.join("\n"))
                    }
                }
                Err(e) => (false, e),
            }
        }
        "show" => {
            let name = args.get(1).map(|s| s.trim()).unwrap_or("");
            if name.is_empty() {
                return (false, "Uso: pkg show <pacote>".to_string());
            }
            match load_cached_packages(prefix) {
                Ok(list) => {
                    if let Some(p) = list.into_iter().find(|x| x.name == name) {
                        (
                            true,
                            format!(
                                "Pacote: {}\nVersao: {}\nArquitetura: {}\nTamanho: {} KB\nDepends: {}\nSHA256: {}\nDescricao: {}",
                                p.name,
                                p.version,
                                p.arch,
                                (p.size_bytes / 1024).max(1),
                                if p.depends.is_empty() { "-" } else { &p.depends },
                                p.sha256,
                                p.description
                            ),
                        )
                    } else {
                        (false, format!("Pacote '{name}' nao encontrado no indice."))
                    }
                }
                Err(e) => (false, e),
            }
        }
        "list-installed" | "list" => {
            let map = read_dpkg_status(prefix);
            if map.is_empty() {
                (true, "(nenhum pacote instalado em $PREFIX)".to_string())
            } else {
                let lines: Vec<String> = map
                    .iter()
                    .map(|(k, v)| {
                        let ver = v.get("version").and_then(|x| x.as_str()).unwrap_or("?");
                        let cnt = v
                            .get("files")
                            .and_then(|x| x.as_array())
                            .map(|a| a.len())
                            .unwrap_or(0);
                        format!("{k} ({ver}) · {cnt} arquivo(s)")
                    })
                    .collect();
                (true, lines.join("\n"))
            }
        }
        "remove" | "uninstall" => {
            let name = args.get(1).map(|s| s.trim()).unwrap_or("");
            if name.is_empty() {
                return (false, "Uso: pkg remove <pacote>".to_string());
            }
            let mut map = read_dpkg_status(prefix);
            if let Some(entry) = map.remove(name) {
                let mut removed = 0usize;
                if let Some(arr) = entry.get("files").and_then(|x| x.as_array()) {
                    for f in arr {
                        if let Some(rel) = f.as_str() {
                            if let Ok(p) = safe_dest_join(prefix, rel) {
                                if fs::remove_file(p).is_ok() {
                                    removed += 1;
                                }
                            }
                        }
                    }
                }
                let _ = write_dpkg_status(prefix, &map);
                (true, format!("Pacote '{name}' removido ({removed} arquivo(s))."))
            } else {
                (false, format!("Pacote '{name}' nao esta instalado."))
            }
        }
        "install" => {
            let targets: Vec<&String> = args.iter().skip(1).filter(|a| !a.starts_with('-')).collect();
            if targets.is_empty() {
                return (false, "Uso: pkg install <pacote>".to_string());
            }
            let list = match load_cached_packages(prefix) {
                Ok(l) => l,
                Err(e) => return (false, e),
            };
            let agent = ureq::AgentBuilder::new()
                .timeout_connect(Duration::from_secs(20))
                .timeout_read(Duration::from_secs(90))
                .build();
            let mut status_map = read_dpkg_status(prefix);
            let mut reports = Vec::new();

            for pkg_name in targets {
                let Some(meta) = list.iter().find(|p| p.name == pkg_name.as_str()) else {
                    return (false, format!("Pacote '{pkg_name}' nao encontrado. Rode `pkg search {pkg_name}`."));
                };
                let url = format!("https://packages.termux.dev/apt/termux-main/{}", meta.filename);
                let resp = match agent.get(&url).call() {
                    Ok(r) => r,
                    Err(e) => return (false, format!("Falha ao baixar {pkg_name}: {e}")),
                };
                let mut deb_bytes = Vec::new();
                if let Err(e) = resp
                    .into_reader()
                    .take(MAX_ARCHIVE_BYTES)
                    .read_to_end(&mut deb_bytes)
                {
                    return (false, format!("Erro lendo .deb de {pkg_name}: {e}"));
                }

                // Verify SHA256 against Termux Packages index
                let digest = hex::encode(Sha256::digest(&deb_bytes));
                if !meta.sha256.is_empty() && digest != meta.sha256 {
                    return (
                        false,
                        format!("SHA256 invalido para {pkg_name}! Download abortado por seguranca."),
                    );
                }

                match unpack_deb_into_prefix(&deb_bytes, prefix) {
                    Ok((files, elf_bins)) => {
                        let count = files.len();
                        status_map.insert(
                            meta.name.clone(),
                            json!({
                                "version": meta.version,
                                "files": files,
                                "elfBins": elf_bins
                            }),
                        );
                        let _ = write_dpkg_status(prefix, &status_map);
                        let mut line = format!(
                            "Instalado: {} ({}) · {count} arquivo(s) em $PREFIX (SHA256 OK)",
                            meta.name, meta.version
                        );
                        if elf_bins > 0 {
                            line.push_str("\nNota Android W^X: binarios ELF nativos em $PREFIX/bin podem exigir execucao via app Termux externo devido a politica targetSdk 37; scripts e bibliotecas ficam acessiveis aqui.");
                        }
                        reports.push(line);
                    }
                    Err(e) => return (false, e),
                }
            }
            (true, reports.join("\n"))
        }
        other => (
            false,
            format!("Subcomando '{other}' desconhecido. Use: update, search, show, install, list-installed ou remove."),
        ),
    }
}

// =========================================================================
// Core Command Runner (Rust archives/grep/pkg + real /system/bin/sh PTY env)
// =========================================================================

fn execute_single(
    root: &Path,
    prefix: &Path,
    cwd_rel: &str,
    tokens: &[String],
    user_env: &BTreeMap<String, String>,
) -> (bool, String, String) {
    if tokens.is_empty() {
        return (true, String::new(), cwd_rel.to_string());
    }

    let mut redir_mode: Option<(bool, String)> = None;
    let mut clean_tokens = Vec::new();
    let mut idx = 0;
    while idx < tokens.len() {
        if (tokens[idx] == ">" || tokens[idx] == ">>") && idx + 1 < tokens.len() {
            redir_mode = Some((tokens[idx] == ">>", tokens[idx + 1].clone()));
            idx += 2;
        } else {
            clean_tokens.push(tokens[idx].clone());
            idx += 1;
        }
    }
    if clean_tokens.is_empty() {
        return (false, "Comando invalido.".to_string(), cwd_rel.to_string());
    }

    let cmd = clean_tokens[0].as_str();
    let mut args = Vec::new();
    for (i, tok) in clean_tokens.iter().skip(1).enumerate() {
        if tok.starts_with('-') || (cmd == "grep" && i == 0) {
            args.push(tok.clone());
        } else {
            args.extend(expand_glob_arg(root, cwd_rel, tok));
        }
    }

    let (ok, output, new_cwd) = match cmd {
        "pkg" | "apt" | "apt-get" => {
            let (ok, out) = run_pkg_command(prefix, &args);
            (ok, out, cwd_rel.to_string())
        }
        "pwd" => {
            let shown = if cwd_rel.is_empty() { "~".to_string() } else { format!("~/{cwd_rel}") };
            (true, shown, cwd_rel.to_string())
        }
        "cd" => {
            let target = args.first().map(|s| s.as_str()).unwrap_or("");
            if target.is_empty() || target == "~" {
                (true, String::new(), String::new())
            } else {
                match resolve_confined(root, cwd_rel, target, true) {
                    Ok((abs, rel)) => {
                        if abs.is_dir() {
                            (true, String::new(), path_to_rel_string(&rel))
                        } else {
                            (false, format!("Nao e pasta: {target}"), cwd_rel.to_string())
                        }
                    }
                    Err(e) => (false, e, cwd_rel.to_string()),
                }
            }
        }
        "sha256sum" => {
            if args.is_empty() {
                (false, "Uso: sha256sum <arquivo>".to_string(), cwd_rel.to_string())
            } else {
                let mut lines = Vec::new();
                for t in &args {
                    match resolve_confined(root, cwd_rel, t, true).and_then(|(p, _)| fs::read(&p).map_err(|e| e.to_string())) {
                        Ok(bytes) => {
                            let h = hex::encode(Sha256::digest(&bytes));
                            lines.push(format!("{h}  {t}"));
                        }
                        Err(e) => return (false, e, cwd_rel.to_string()),
                    }
                }
                (true, lines.join("\n"), cwd_rel.to_string())
            }
        }
        "zip" => {
            if args.len() < 2 {
                (false, "Uso: zip <saida.zip> <arquivos...>".to_string(), cwd_rel.to_string())
            } else {
                match resolve_confined(root, cwd_rel, &args[0], false) {
                    Ok((out_path, _)) => {
                        if let Some(parent) = out_path.parent() {
                            let _ = fs::create_dir_all(parent);
                        }
                        let mut collected = Vec::new();
                        for t in &args[1..] {
                            if let Ok((p, _)) = resolve_confined(root, cwd_rel, t, true) {
                                collect_files_recursive(root, &p, &mut collected, false);
                            }
                        }
                        if collected.is_empty() {
                            (false, "Nenhum arquivo encontrado para compactar.".to_string(), cwd_rel.to_string())
                        } else if let Ok(file) = File::create(&out_path) {
                            let mut zw = ZipWriter::new(file);
                            let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
                            let mut seen = BTreeSet::new();
                            for (rel, abs) in &collected {
                                if !seen.insert(rel.clone()) {
                                    continue;
                                }
                                if let Ok(bytes) = fs::read(abs) {
                                    let _ = zw.start_file(rel, opts);
                                    let _ = zw.write_all(&bytes);
                                }
                            }
                            let _ = zw.finish();
                            (true, format!("ZIP criado: {} ({} arquivo(s))", args[0], seen.len()), cwd_rel.to_string())
                        } else {
                            (false, "Falha ao gravar arquivo ZIP.".to_string(), cwd_rel.to_string())
                        }
                    }
                    Err(e) => (false, e, cwd_rel.to_string()),
                }
            }
        }
        "unzip" => {
            let list_only = args.iter().any(|a| a == "-l");
            let pos: Vec<&String> = args.iter().filter(|a| !a.starts_with('-')).collect();
            if pos.is_empty() {
                (false, "Uso: unzip [-l] <arquivo.zip> [destino]".to_string(), cwd_rel.to_string())
            } else {
                let archive_arg = pos[0];
                let dest_arg = pos.get(1).map(|s| s.as_str()).unwrap_or("");
                match resolve_confined(root, cwd_rel, archive_arg, true) {
                    Ok((src_abs, _)) => match File::open(&src_abs).and_then(|f| Ok(ZipArchive::new(f))) {
                        Ok(Ok(mut za)) => {
                            let dest_root = match resolve_confined(root, cwd_rel, dest_arg, false) {
                                Ok((d, _)) => d,
                                Err(e) => return (false, e, cwd_rel.to_string()),
                            };
                            let mut total = 0u64;
                            let mut lines = Vec::new();
                            for i in 0..za.len() {
                                let Ok(mut entry) = za.by_index(i) else { continue };
                                let name = entry.name().to_string();
                                total = total.saturating_add(entry.size());
                                if total > MAX_ARCHIVE_BYTES {
                                    return (false, "ZIP excede limite de seguranca (48 MB).".to_string(), cwd_rel.to_string());
                                }
                                let Ok(dst) = safe_dest_join(&dest_root, &name) else {
                                    return (false, format!("Caminho suspeito bloqueado: {name}"), cwd_rel.to_string());
                                };
                                if list_only {
                                    lines.push(format!("{:>8}  {}", entry.size(), name));
                                } else if entry.is_dir() {
                                    let _ = fs::create_dir_all(&dst);
                                } else {
                                    if let Some(parent) = dst.parent() {
                                        let _ = fs::create_dir_all(parent);
                                    }
                                    if let Ok(mut out_f) = File::create(&dst) {
                                        let _ = io::copy(&mut entry, &mut out_f);
                                        lines.push(format!("extraido: {name}"));
                                    }
                                }
                            }
                            (true, if lines.is_empty() { "ZIP vazio.".to_string() } else { lines.join("\n") }, cwd_rel.to_string())
                        }
                        _ => (false, "Arquivo ZIP invalido ou corrompido.".to_string(), cwd_rel.to_string()),
                    },
                    Err(e) => (false, e, cwd_rel.to_string()),
                }
            }
        }
        "tar" => {
            if args.len() < 2 {
                (false, "Uso: tar -czf|-xzf|-tzf <arquivo> [alvos...]".to_string(), cwd_rel.to_string())
            } else {
                let flags = &args[0];
                let archive_arg = &args[1];
                let use_gz = flags.contains('z') || archive_arg.ends_with(".gz") || archive_arg.ends_with(".tgz");
                if flags.contains('c') {
                    let targets = &args[2..];
                    if targets.is_empty() {
                        (false, "Informe ao menos um arquivo ou pasta.".to_string(), cwd_rel.to_string())
                    } else {
                        match resolve_confined(root, cwd_rel, archive_arg, false) {
                            Ok((out_abs, _)) => {
                                let mut collected = Vec::new();
                                for t in targets {
                                    if let Ok((p, _)) = resolve_confined(root, cwd_rel, t, true) {
                                        collect_files_recursive(root, &p, &mut collected, false);
                                    }
                                }
                                let mut raw_tar = Vec::new();
                                {
                                    let mut builder = Builder::new(&mut raw_tar);
                                    for (rel, abs) in &collected {
                                        if let Ok(mut f) = File::open(abs) {
                                            let _ = builder.append_file(rel, &mut f);
                                        }
                                    }
                                    let _ = builder.finish();
                                }
                                let write_res = if use_gz {
                                    let mut enc = GzEncoder::new(Vec::new(), Compression::default());
                                    let _ = enc.write_all(&raw_tar);
                                    enc.finish().and_then(|gz| fs::write(&out_abs, gz))
                                } else {
                                    fs::write(&out_abs, raw_tar)
                                };
                                match write_res {
                                    Ok(_) => (true, format!("TAR criado: {archive_arg} ({} arquivo(s))", collected.len()), cwd_rel.to_string()),
                                    Err(e) => (false, e.to_string(), cwd_rel.to_string()),
                                }
                            }
                            Err(e) => (false, e, cwd_rel.to_string()),
                        }
                    }
                } else if flags.contains('t') || flags.contains('x') {
                    let list_only = flags.contains('t');
                    let dest_arg = args.get(2).map(|s| s.as_str()).unwrap_or("");
                    match resolve_confined(root, cwd_rel, archive_arg, true) {
                        Ok((src_abs, _)) => match fs::read(&src_abs) {
                            Ok(bytes) => {
                                let tar_data: Vec<u8> = if use_gz {
                                    let dec = GzDecoder::new(&bytes[..]);
                                    let mut buf = Vec::new();
                                    let _ = dec.take(MAX_ARCHIVE_BYTES).read_to_end(&mut buf);
                                    buf
                                } else {
                                    bytes
                                };
                                let dest_root = match resolve_confined(root, cwd_rel, dest_arg, false) {
                                    Ok((d, _)) => d,
                                    Err(e) => return (false, e, cwd_rel.to_string()),
                                };
                                let mut ar = Archive::new(Cursor::new(tar_data));
                                let mut lines = Vec::new();
                                let mut total = 0u64;
                                if let Ok(entries) = ar.entries() {
                                    for item in entries.flatten() {
                                        let etype = item.header().entry_type();
                                        let sz = item.size();
                                        total = total.saturating_add(sz);
                                        if total > MAX_ARCHIVE_BYTES {
                                            return (false, "TAR excede limite de seguranca (48 MB).".to_string(), cwd_rel.to_string());
                                        }
                                        let p_str = item.path().map(|p| p.to_string_lossy().to_string()).unwrap_or_default();
                                        if list_only {
                                            lines.push(format!("{sz:>8}  {p_str}"));
                                        } else if etype == EntryType::Regular {
                                            if let Ok(dst) = safe_dest_join(&dest_root, &p_str) {
                                                if let Some(parent) = dst.parent() {
                                                    let _ = fs::create_dir_all(parent);
                                                }
                                                let mut item = item;
                                                if let Ok(mut f) = File::create(&dst) {
                                                    let _ = io::copy(&mut item, &mut f);
                                                    lines.push(format!("extraido: {p_str}"));
                                                }
                                            }
                                        } else if etype.is_dir() {
                                            if let Ok(dst) = safe_dest_join(&dest_root, &p_str) {
                                                let _ = fs::create_dir_all(dst);
                                            }
                                        }
                                    }
                                }
                                (true, if lines.is_empty() { "TAR vazio.".to_string() } else { lines.join("\n") }, cwd_rel.to_string())
                            }
                            Err(e) => (false, e.to_string(), cwd_rel.to_string()),
                        },
                        Err(e) => (false, e, cwd_rel.to_string()),
                    }
                } else {
                    (false, "Use -czf (criar), -xzf (extrair) ou -tzf (listar).".to_string(), cwd_rel.to_string())
                }
            }
        }
        "gzip" => {
            let Some(t) = args.first() else {
                return (false, "Uso: gzip <arquivo>".to_string(), cwd_rel.to_string());
            };
            match resolve_confined(root, cwd_rel, t, true) {
                Ok((src, _)) => match fs::read(&src) {
                    Ok(bytes) => {
                        let out_rel = format!("{t}.gz");
                        match resolve_confined(root, cwd_rel, &out_rel, false) {
                            Ok((dst, _)) => {
                                let mut enc = GzEncoder::new(Vec::new(), Compression::default());
                                let _ = enc.write_all(&bytes);
                                match enc.finish().and_then(|gz| fs::write(dst, gz)) {
                                    Ok(_) => (true, format!("Compactado: {out_rel}"), cwd_rel.to_string()),
                                    Err(e) => (false, e.to_string(), cwd_rel.to_string()),
                                }
                            }
                            Err(e) => (false, e, cwd_rel.to_string()),
                        }
                    }
                    Err(e) => (false, e.to_string(), cwd_rel.to_string()),
                },
                Err(e) => (false, e, cwd_rel.to_string()),
            }
        }
        "gunzip" => {
            let Some(t) = args.first() else {
                return (false, "Uso: gunzip <arquivo.gz>".to_string(), cwd_rel.to_string());
            };
            if !t.ends_with(".gz") {
                return (false, "Informe um arquivo .gz".to_string(), cwd_rel.to_string());
            }
            let out_rel = &t[..t.len() - 3];
            match resolve_confined(root, cwd_rel, t, true) {
                Ok((src, _)) => match fs::read(&src) {
                    Ok(bytes) => {
                        let dec = GzDecoder::new(&bytes[..]);
                        let mut out = Vec::new();
                        if dec.take(MAX_ARCHIVE_BYTES).read_to_end(&mut out).is_err() {
                            return (false, "Arquivo .gz invalido.".to_string(), cwd_rel.to_string());
                        }
                        match resolve_confined(root, cwd_rel, out_rel, false) {
                            Ok((dst, _)) => match fs::write(dst, &out) {
                                Ok(_) => (true, format!("Descompactado: {out_rel} ({} B)", out.len()), cwd_rel.to_string()),
                                Err(e) => (false, e.to_string(), cwd_rel.to_string()),
                            },
                            Err(e) => (false, e, cwd_rel.to_string()),
                        }
                    }
                    Err(e) => (false, e.to_string(), cwd_rel.to_string()),
                },
                Err(e) => (false, e, cwd_rel.to_string()),
            }
        }
        _ => {
            // Execute real Android shell (/system/bin/sh) inside workspace with $PREFIX
            let work_dir = resolve_confined(root, cwd_rel, "", true)
                .map(|(p, _)| p)
                .unwrap_or_else(|_| root.to_path_buf());
            let raw_cmd = clean_tokens.join(" ");
            let mut command = Command::new("/system/bin/sh");
            command
                .arg("-c")
                .arg(&raw_cmd)
                .current_dir(&work_dir)
                .env("HOME", root)
                .env("PREFIX", prefix)
                .env("PATH", format!("{}/bin:/system/bin:/system/xbin", prefix.to_string_lossy()));
            for (k, v) in user_env {
                if !k.contains("KEY") && !k.contains("TOKEN") && !k.contains("SECRET") {
                    command.env(k, v);
                }
            }
            match command.output() {
                Ok(res) => {
                    let mut combined = String::from_utf8_lossy(&res.stdout).to_string();
                    let err_txt = String::from_utf8_lossy(&res.stderr);
                    if !err_txt.is_empty() {
                        if !combined.is_empty() && !combined.ends_with('\n') {
                            combined.push('\n');
                        }
                        combined.push_str(&err_txt);
                    }
                    if combined.len() > 32 * 1024 {
                        combined.truncate(32 * 1024);
                        combined.push_str("\n... (saida truncada)");
                    }
                    (res.status.success(), combined.trim_end().to_string(), cwd_rel.to_string())
                }
                Err(e) => (false, format!("Erro ao executar shell: {e}"), cwd_rel.to_string()),
            }
        }
    };

    if ok {
        if let Some((append, dest_file)) = redir_mode {
            match resolve_confined(root, &new_cwd, &dest_file, false) {
                Ok((dst, _)) => {
                    if let Some(parent) = dst.parent() {
                        let _ = fs::create_dir_all(parent);
                    }
                    let mut content = output;
                    if !content.is_empty() && !content.ends_with('\n') {
                        content.push('\n');
                    }
                    let write_res = if append {
                        OpenOptions::new()
                            .create(true)
                            .append(true)
                            .open(&dst)
                            .and_then(|mut f| f.write_all(content.as_bytes()))
                    } else {
                        fs::write(&dst, content.as_bytes())
                    };
                    return match write_res {
                        Ok(_) => (true, format!("Gravado em {dest_file}"), new_cwd),
                        Err(e) => (false, e.to_string(), new_cwd),
                    };
                }
                Err(e) => return (false, e, new_cwd),
            }
        }
    }

    (ok, output, new_cwd)
}

fn run_command_chain(
    workspace_dir: &str,
    prefix_dir: &str,
    cwd_rel: &str,
    command_line: &str,
    env_json: &str,
) -> (bool, String, String) {
    let root = Path::new(workspace_dir);
    let prefix = if prefix_dir.trim().is_empty() {
        root.join(".prefix")
    } else {
        PathBuf::from(prefix_dir)
    };
    let _ = fs::create_dir_all(root);
    let _ = fs::create_dir_all(prefix.join("bin"));
    let _ = fs::create_dir_all(prefix.join("tmp"));

    let env_map = parse_env(env_json);
    let all_tokens = tokenize_with_ops(command_line);
    if all_tokens.is_empty() {
        return (true, String::new(), cwd_rel.to_string());
    }

    let mut cur_cwd = cwd_rel.to_string();
    let mut outputs = Vec::new();
    let mut last_ok = true;
    let mut segment = Vec::new();
    let mut pending_and = false;

    for tok in all_tokens.into_iter().chain(std::iter::once(";".to_string())) {
        if tok == ";" || tok == "&&" {
            let next_and = tok == "&&";
            if !segment.is_empty() {
                if !pending_and || last_ok {
                    let (ok, out, nc) = execute_single(root, &prefix, &cur_cwd, &segment, &env_map);
                    last_ok = ok;
                    cur_cwd = nc;
                    if !out.is_empty() {
                        outputs.push(out);
                    }
                }
                segment.clear();
            }
            pending_and = next_and;
        } else {
            segment.push(tok);
        }
    }

    (last_ok, outputs.join("\n"), cur_cwd)
}

// =========================================================================
// Humanized Gemini API Error Interceptor
// =========================================================================

fn humanize_status_error(code: u16, raw_body: &str) -> String {
    let lower = raw_body.to_lowercase();
    if code == 401
        || code == 403
        || lower.contains("api_key_invalid")
        || lower.contains("api key not valid")
        || lower.contains("permission_denied")
    {
        return "Chave da API do Gemini invalida ou sem permissao. Abra a engrenagem (Configuracoes -> Cofre) e verifique sua GEMINI_API_KEY.".to_string();
    }
    if lower.contains("token")
        && (lower.contains("exceed")
            || lower.contains("limit")
            || lower.contains("too long")
            || lower.contains("max_tokens")
            || lower.contains("maximum"))
        || code == 413
    {
        return "A conversa ou os arquivos anexados ultrapassaram o limite de tokens deste modelo. Abra uma nova conversa ou envie trechos menores.".to_string();
    }
    if code == 429 || lower.contains("resource_exhausted") || lower.contains("quota") || lower.contains("rate limit") {
        return "Limite de requisicoes ou cota gratuita atingida no momento. Aguarde alguns segundos ou troque para um modelo mais leve (ex.: Flash Lite) nas configuracoes.".to_string();
    }
    if code == 404 || lower.contains("not_found") || lower.contains("is not found") {
        return "O modelo selecionado nao esta disponivel para sua chave agora. Escolha outro modelo na engrenagem (Configuracoes).".to_string();
    }
    if code == 400 {
        if lower.contains("paid") || lower.contains("billing") {
            return "Este modelo exige uma chave Gemini vinculada a faturamento ativo. Selecione Flash Lite ou Helium nas configuracoes.".to_string();
        }
        return "A requisicao foi recusada pela API (400). Tente iniciar uma nova conversa ou verificar o modelo selecionado.".to_string();
    }
    if code == 408 || code == 504 {
        return "Tempo limite esgotado esperando resposta da API. Tente novamente com um pedido mais curto.".to_string();
    }
    if matches!(code, 500 | 502 | 503) {
        return "Os servidores do Gemini estao instaveis ou sobrecarregados agora. Tente novamente em instantes.".to_string();
    }
    format!("A API do Gemini retornou erro ({code}). Tente novamente em alguns segundos.")
}

fn humanize_network_error(err: &ureq::Error) -> String {
    let msg = err.to_string().to_lowercase();
    if msg.contains("timed out") || msg.contains("timeout") {
        return "Tempo limite de conexao esgotado. Verifique sua internet ou tente um pedido menor.".to_string();
    }
    if msg.contains("dns") || msg.contains("resolve") || msg.contains("failed to lookup") || msg.contains("connection refused") {
        return "Sem conexao com a internet ou falha de DNS. Verifique seu Wi-Fi ou dados moveis.".to_string();
    }
    if msg.contains("tls") || msg.contains("ssl") || msg.contains("certificate") {
        return "Falha de seguranca TLS ao conectar no Google. Verifique a data/hora do aparelho.".to_string();
    }
    "Nao foi possivel conectar a API do Gemini. Verifique sua conexao e tente novamente.".to_string()
}

// =========================================================================
// Gemini Interactions API + Rust Workspace & Shell Tools
// =========================================================================

fn workspace_tools() -> Value {
    json!([
        {
            "type": "function",
            "name": "list_files",
            "description": "Lista arquivos e pastas dentro do workspace local do projeto.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "Subpasta opcional (vazio para raiz)" }
                }
            }
        },
        {
            "type": "function",
            "name": "read_file",
            "description": "Le o conteudo de um arquivo de texto dentro do workspace.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "Caminho relativo do arquivo" }
                },
                "required": ["path"]
            }
        },
        {
            "type": "function",
            "name": "write_file",
            "description": "Cria ou sobrescreve um arquivo dentro do workspace local.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "Caminho relativo do arquivo" },
                    "content": { "type": "string", "description": "Conteudo completo do arquivo" }
                },
                "required": ["path", "content"]
            }
        },
        {
            "type": "function",
            "name": "search_files",
            "description": "Busca texto dentro dos arquivos do workspace (grep rapido em Rust).",
            "parameters": {
                "type": "object",
                "properties": {
                    "query": { "type": "string", "description": "Texto a procurar" }
                },
                "required": ["query"]
            }
        },
        {
            "type": "function",
            "name": "run_command",
            "description": "Executa comando no terminal do app (sh em $HOME/$PREFIX + pkg/apt/tar/zip/unzip).",
            "parameters": {
                "type": "object",
                "properties": {
                    "command": { "type": "string", "description": "Comando shell a executar" }
                },
                "required": ["command"]
            }
        }
    ])
}

struct JniBridge<'a, 'local> {
    env: &'a mut JNIEnv<'local>,
    obj: &'a JObject<'local>,
}

impl<'a, 'local> JniBridge<'a, 'local> {
    fn emit_progress(&mut self, stage: &str, detail: &str) {
        if self.obj.is_null() {
            return;
        }
        let Ok(s1) = self.env.new_string(stage) else { return };
        let Ok(s2) = self.env.new_string(detail) else { return };
        let o1 = JObject::from(s1);
        let o2 = JObject::from(s2);
        let _ = self.env.call_method(
            self.obj,
            "onProgress",
            "(Ljava/lang/String;Ljava/lang/String;)V",
            &[JValue::Object(&o1), JValue::Object(&o2)],
        );
        if self.env.exception_check().unwrap_or(false) {
            let _ = self.env.exception_clear();
        }
        let _ = self.env.delete_local_ref(o1);
        let _ = self.env.delete_local_ref(o2);
    }

    fn call_saf_tool(&mut self, tool: &str, args_json: &str) -> Option<String> {
        if self.obj.is_null() {
            return None;
        }
        let s1 = self.env.new_string(tool).ok()?;
        let s2 = self.env.new_string(args_json).ok()?;
        let o1 = JObject::from(s1);
        let o2 = JObject::from(s2);
        let res = self.env.call_method(
            self.obj,
            "handleSafTool",
            "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
            &[JValue::Object(&o1), JValue::Object(&o2)],
        );
        if self.env.exception_check().unwrap_or(false) {
            let _ = self.env.exception_clear();
            let _ = self.env.delete_local_ref(o1);
            let _ = self.env.delete_local_ref(o2);
            return None;
        }
        let _ = self.env.delete_local_ref(o1);
        let _ = self.env.delete_local_ref(o2);
        match res.and_then(|v| v.l()) {
            Ok(ret_obj) if !ret_obj.is_null() => {
                let jstr = JString::from(ret_obj);
                let out = self.env.get_string(&jstr).ok().map(|s| s.into());
                let _ = self.env.delete_local_ref(JObject::from(jstr));
                out
            }
            _ => None,
        }
    }
}

fn exec_ai_tool(
    root: &Path,
    prefix: &Path,
    saf_mode: bool,
    bridge: &mut JniBridge,
    name: &str,
    args: &Value,
    env_json: &str,
    tool_actions: &mut Vec<String>,
    trace_log: &mut Vec<String>,
    preview_html: &mut Option<String>,
) -> String {
    match name {
        "list_files" => {
            let rel = args.get("path").and_then(|v| v.as_str()).unwrap_or("");
            let msg = format!("Listando arquivos em '{}'...", if rel.is_empty() { "/" } else { rel });
            bridge.emit_progress("tool", &msg);
            trace_log.push(msg);
            tool_actions.push(format!("list_files({rel})"));
            if saf_mode {
                if let Some(res) = bridge.call_saf_tool("list_files", &args.to_string()) {
                    return res;
                }
            }
            match resolve_confined(root, "", rel, true) {
                Ok((abs, _)) => {
                    let mut items = Vec::new();
                    collect_files_recursive(root, &abs, &mut items, true);
                    let list: Vec<Value> = items
                        .into_iter()
                        .take(500)
                        .map(|(p, a)| {
                            let sz = fs::metadata(a).map(|m| m.len()).unwrap_or(0);
                            json!({ "path": p, "bytes": sz })
                        })
                        .collect();
                    json!({ "files": list }).to_string()
                }
                Err(e) => json!({ "error": e }).to_string(),
            }
        }
        "read_file" => {
            let rel = args.get("path").and_then(|v| v.as_str()).unwrap_or("");
            let msg = format!("Lendo {rel}...");
            bridge.emit_progress("tool", &msg);
            trace_log.push(msg);
            tool_actions.push(format!("read_file({rel})"));
            if saf_mode {
                if let Some(res) = bridge.call_saf_tool("read_file", &args.to_string()) {
                    return res;
                }
            }
            match resolve_confined(root, "", rel, true) {
                Ok((p, _)) => match fs::read(&p) {
                    Ok(bytes) => {
                        let truncated = bytes.len() > MAX_READ_BYTES;
                        let slice = if truncated { &bytes[..MAX_READ_BYTES] } else { &bytes[..] };
                        json!({
                            "path": rel,
                            "truncated": truncated,
                            "content": String::from_utf8_lossy(slice)
                        })
                        .to_string()
                    }
                    Err(e) => json!({ "error": e.to_string() }).to_string(),
                },
                Err(e) => json!({ "error": e }).to_string(),
            }
        }
        "write_file" => {
            let rel = args.get("path").and_then(|v| v.as_str()).unwrap_or("");
            let content = args.get("content").and_then(|v| v.as_str()).unwrap_or("");
            let msg = format!("Escrevendo {rel}...");
            bridge.emit_progress("tool", &msg);
            trace_log.push(msg);
            tool_actions.push(format!("write_file({rel})"));
            let lower = rel.to_lowercase();
            if saf_mode {
                if let Some(res) = bridge.call_saf_tool("write_file", &args.to_string()) {
                    if (lower.ends_with(".html") || lower.ends_with(".htm")) && !res.contains("\"error\"") {
                        *preview_html = Some(content.to_string());
                    }
                    return res;
                }
            }
            match resolve_confined(root, "", rel, false) {
                Ok((p, _)) => {
                    if let Some(parent) = p.parent() {
                        let _ = fs::create_dir_all(parent);
                    }
                    match fs::write(&p, content) {
                        Ok(_) => {
                            if lower.ends_with(".html") || lower.ends_with(".htm") {
                                *preview_html = Some(content.to_string());
                            }
                            json!({ "ok": true, "path": rel, "bytes": content.len() }).to_string()
                        }
                        Err(e) => json!({ "error": e.to_string() }).to_string(),
                    }
                }
                Err(e) => json!({ "error": e }).to_string(),
            }
        }
        "search_files" => {
            let query = args.get("query").and_then(|v| v.as_str()).unwrap_or("").trim();
            let msg = format!("Buscando '{query}' no projeto...");
            bridge.emit_progress("tool", &msg);
            trace_log.push(msg);
            tool_actions.push(format!("search_files({query})"));
            if query.is_empty() {
                return json!({ "error": "Informe o texto da busca." }).to_string();
            }
            if saf_mode {
                if let Some(res) = bridge.call_saf_tool("search_files", &args.to_string()) {
                    return res;
                }
            }
            let hits = search_workspace_text(root, query, 80);
            json!({ "matches": hits }).to_string()
        }
        "run_command" => {
            let cmd = args.get("command").and_then(|v| v.as_str()).unwrap_or("");
            let short = if cmd.chars().count() > 48 {
                format!("{}...", cmd.chars().take(48).collect::<String>())
            } else {
                cmd.to_string()
            };
            let msg = format!("Executando comando: {short}");
            bridge.emit_progress("tool", &msg);
            trace_log.push(msg);
            tool_actions.push(format!("run_command({cmd})"));
            let (ok, out, _) = run_command_chain(
                &root.to_string_lossy(),
                &prefix.to_string_lossy(),
                "",
                cmd,
                env_json,
            );
            json!({ "ok": ok, "output": out }).to_string()
        }
        _ => json!({ "error": format!("Ferramenta desconhecida: {name}") }).to_string(),
    }
}

fn call_gemini_with_tools(
    api_key: &str,
    model: &str,
    system_instruction: &str,
    history_json: &str,
    workspace_dir: &str,
    prefix_dir: &str,
    env_json: &str,
    bridge: &mut JniBridge,
) -> Result<Value, String> {
    if api_key.trim().is_empty() {
        return Err("Nenhuma GEMINI_API_KEY configurada. Abra a engrenagem (Configuracoes -> Cofre) para adicionar sua chave.".to_string());
    }

    let saf_mode = workspace_dir.starts_with("saf://");
    let root = Path::new(workspace_dir);
    let prefix = Path::new(prefix_dir);
    if !saf_mode {
        let _ = fs::create_dir_all(root);
    }
    let _ = fs::create_dir_all(prefix);

    let parsed: Value = serde_json::from_str(history_json).unwrap_or_else(|_| json!([]));
    let mut input_steps: Vec<Value> = Vec::new();
    if let Some(arr) = parsed.as_array() {
        for m in arr {
            let role = m.get("role").and_then(|v| v.as_str()).unwrap_or("user");
            let text = m.get("text").and_then(|v| v.as_str()).unwrap_or("");
            let is_model = role == "assistant" || role == "model";
            input_steps.push(json!({
                "type": if is_model { "model_output" } else { "user_input" },
                "content": [{ "type": "text", "text": text }]
            }));
        }
    }

    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(20))
        .timeout_read(Duration::from_secs(90))
        .build();

    let tools = workspace_tools();
    let mut tool_actions = Vec::new();
    let mut trace_log = Vec::new();
    let mut preview_html: Option<String> = None;

    for round in 0..MAX_TOOL_ROUNDS {
        let think_msg = if round == 0 {
            format!("Pensando com {model}...")
        } else {
            format!("Analisando resultado e continuando ({model} · etapa {})...", round + 1)
        };
        bridge.emit_progress("thinking", &think_msg);
        trace_log.push(think_msg);

        let mut body = json!({
            "model": model,
            "input": input_steps,
            "tools": tools,
            "store": false
        });
        if !system_instruction.trim().is_empty() {
            body["system_instruction"] = json!(system_instruction);
        }

        let resp = agent
            .post("https://generativelanguage.googleapis.com/v1beta/interactions")
            .set("x-goog-api-key", api_key)
            .set("Content-Type", "application/json")
            .send_json(body);

        let v: Value = match resp {
            Ok(r) => r
                .into_json()
                .map_err(|_| "A resposta da API veio incompleta. Tente novamente.".to_string())?,
            Err(ureq::Error::Status(code, r)) => {
                let raw = r.into_string().unwrap_or_default();
                return Err(humanize_status_error(code, &raw));
            }
            Err(err) => return Err(humanize_network_error(&err)),
        };

        let status = v.get("status").and_then(|s| s.as_str()).unwrap_or("");
        if status == "failed" {
            let reason = v
                .get("error")
                .and_then(|e| e.get("message"))
                .and_then(|m| m.as_str())
                .unwrap_or("Execucao interrompida.");
            return Err(humanize_status_error(400, reason));
        }

        let steps = v.get("steps").and_then(|s| s.as_array()).cloned().unwrap_or_default();
        let has_calls = steps
            .iter()
            .any(|s| s.get("type").and_then(|t| t.as_str()) == Some("function_call"));
        let mut function_calls = Vec::new();
        for step in &steps {
            let st_type = step.get("type").and_then(|t| t.as_str()).unwrap_or("");
            if st_type == "function_call" {
                function_calls.push(step.clone());
            } else if st_type == "thought" || (st_type == "model_output" && has_calls) {
                if let Some(parts) = step.get("content").and_then(|x| x.as_array()) {
                    for p in parts {
                        if let Some(t) = p.get("text").and_then(|x| x.as_str()) {
                            let clean = t.trim();
                            if !clean.is_empty() {
                                let preview_t = clean.chars().take(140).collect::<String>();
                                bridge.emit_progress("thought", &preview_t);
                                trace_log.push(format!("Raciocinio: {preview_t}"));
                            }
                        }
                    }
                }
            }
        }

        if function_calls.is_empty() {
            bridge.emit_progress("done", "Finalizando resposta...");
            let mut text = v
                .get("output_text")
                .and_then(|x| x.as_str())
                .unwrap_or("")
                .to_string();
            if text.is_empty() {
                for step in &steps {
                    if step.get("type").and_then(|x| x.as_str()) != Some("model_output") {
                        continue;
                    }
                    if let Some(parts) = step.get("content").and_then(|x| x.as_array()) {
                        for p in parts {
                            if p.get("type").and_then(|x| x.as_str()) == Some("text") {
                                if let Some(t) = p.get("text").and_then(|x| x.as_str()) {
                                    text.push_str(t);
                                }
                            }
                        }
                    }
                }
            }
            return Ok(json!({
                "ok": true,
                "output": if text.is_empty() { "Acao concluida.".to_string() } else { text },
                "toolActions": tool_actions,
                "traceLog": trace_log,
                "previewHtml": preview_html
            }));
        }

        input_steps.extend(steps);
        for call in function_calls {
            let call_id = call.get("id").and_then(|x| x.as_str()).unwrap_or("");
            let name = call.get("name").and_then(|x| x.as_str()).unwrap_or("");
            let args = call.get("arguments").cloned().unwrap_or_else(|| json!({}));
            let result = exec_ai_tool(
                root,
                prefix,
                saf_mode,
                bridge,
                name,
                &args,
                env_json,
                &mut tool_actions,
                &mut trace_log,
                &mut preview_html,
            );
            input_steps.push(json!({
                "type": "function_result",
                "call_id": call_id,
                "name": name,
                "result": result
            }));
        }
    }

    Err("A IA precisou de muitas etapas seguidas nesta resposta. Divida a tarefa em passos menores.".to_string())
}

fn search_workspace_text(root: &Path, query: &str, max_hits: usize) -> Vec<Value> {
    let q_lower = query.to_lowercase();
    let mut files = Vec::new();
    collect_files_recursive(root, root, &mut files, true);
    let mut hits = Vec::new();

    for (rel, abs) in files {
        if hits.len() >= max_hits {
            break;
        }
        let Ok(bytes) = fs::read(&abs) else { continue };
        if bytes.len() > MAX_READ_BYTES || bytes.contains(&0) {
            continue;
        }
        let text = String::from_utf8_lossy(&bytes);
        for (idx, line) in text.lines().enumerate() {
            if line.to_lowercase().contains(&q_lower) {
                hits.push(json!({
                    "path": rel,
                    "line": idx + 1,
                    "snippet": line.trim().chars().take(120).collect::<String>()
                }));
                if hits.len() >= max_hits {
                    break;
                }
            }
        }
    }
    hits
}

fn export_workspace_zip(root: &Path, out_zip: &Path) -> Result<usize, String> {
    let mut files = Vec::new();
    collect_files_recursive(root, root, &mut files, true);
    if files.is_empty() {
        return Err("Workspace vazio para exportar.".to_string());
    }
    if let Some(parent) = out_zip.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let f = File::create(out_zip).map_err(|e| e.to_string())?;
    let mut zw = ZipWriter::new(f);
    let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
    let mut count = 0usize;
    for (rel, abs) in files {
        if let Ok(bytes) = fs::read(abs) {
            if zw.start_file(&rel, opts).is_ok() && zw.write_all(&bytes).is_ok() {
                count += 1;
            }
        }
    }
    zw.finish().map_err(|e| e.to_string())?;
    Ok(count)
}

fn estimate_tokens_count(text: &str) -> usize {
    if text.trim().is_empty() {
        return 0;
    }
    let chars = text.chars().count();
    let words = text.split_whitespace().count();
    let by_chars = (chars + 3) / 4;
    let by_words = (words * 4 + 2) / 3;
    by_chars.max(by_words)
}

fn build_unified_diff(old_text: &str, new_text: &str, label: &str) -> String {
    let old_lines: Vec<&str> = old_text.lines().collect();
    let new_lines: Vec<&str> = new_text.lines().collect();
    if old_lines == new_lines {
        return format!("--- {label}\n+++ {label}\n(sem alteracoes)");
    }

    let n = old_lines.len();
    let m = new_lines.len();
    if n.saturating_mul(m) > 250_000 {
        let mut out = format!("--- a/{label}\n+++ b/{label}\n@@ -1,{n} +1,{m} @@\n");
        let max_lines = 120usize;
        for line in old_lines.iter().take(max_lines) {
            out.push('-');
            out.push_str(line);
            out.push('\n');
        }
        for line in new_lines.iter().take(max_lines) {
            out.push('+');
            out.push_str(line);
            out.push('\n');
        }
        return out;
    }

    let mut dp = vec![vec![0u32; m + 1]; n + 1];
    for i in (0..n).rev() {
        for j in (0..m).rev() {
            dp[i][j] = if old_lines[i] == new_lines[j] {
                dp[i + 1][j + 1] + 1
            } else {
                dp[i + 1][j].max(dp[i][j + 1])
            };
        }
    }

    let mut ops: Vec<(char, &str)> = Vec::with_capacity(n + m);
    let (mut i, mut j) = (0usize, 0usize);
    while i < n && j < m {
        if old_lines[i] == new_lines[j] {
            ops.push((' ', old_lines[i]));
            i += 1;
            j += 1;
        } else if dp[i + 1][j] >= dp[i][j + 1] {
            ops.push(('-', old_lines[i]));
            i += 1;
        } else {
            ops.push(('+', new_lines[j]));
            j += 1;
        }
    }
    while i < n {
        ops.push(('-', old_lines[i]));
        i += 1;
    }
    while j < m {
        ops.push(('+', new_lines[j]));
        j += 1;
    }

    let added = ops.iter().filter(|(k, _)| *k == '+').count();
    let removed = ops.iter().filter(|(k, _)| *k == '-').count();
    let mut out = format!("--- a/{label}\n+++ b/{label}\n@@ -{n} +{m} (+{added}/-{removed}) @@\n");

    let mut idx = 0usize;
    let total = ops.len();
    let mut shown = 0usize;
    while idx < total && shown < 260 {
        if ops[idx].0 != ' ' {
            let start = idx.saturating_sub(2);
            let mut end = idx + 1;
            while end < total && (ops[end].0 != ' ' || (end + 1 < total && ops[end + 1].0 != ' ')) {
                end += 1;
            }
            let ctx_end = (end + 2).min(total);
            if start > 0 && idx > 2 {
                out.push_str("...\n");
            }
            for k in start..ctx_end {
                out.push(ops[k].0);
                out.push_str(ops[k].1);
                out.push('\n');
                shown += 1;
                if shown >= 260 {
                    out.push_str("... (diff truncado)\n");
                    break;
                }
            }
            idx = ctx_end;
        } else {
            idx += 1;
        }
    }
    out
}

// =========================================================================
// JNI Entrypoints
// =========================================================================

#[no_mangle]
pub extern "system" fn Java_com_gemai_studio_NativeCore_execCommand(
    mut env: JNIEnv,
    _cls: JClass,
    workspace_dir: JString,
    prefix_dir: JString,
    cwd_rel: JString,
    command_line: JString,
    env_json: JString,
) -> jstring {
    let ws = jstr_to_string(&mut env, workspace_dir);
    let px = jstr_to_string(&mut env, prefix_dir);
    let cwd = jstr_to_string(&mut env, cwd_rel);
    let cmd = jstr_to_string(&mut env, command_line);
    let ev = jstr_to_string(&mut env, env_json);
    let out = catch_unwind(AssertUnwindSafe(|| run_command_chain(&ws, &px, &cwd, &cmd, &ev)))
        .unwrap_or_else(|_| (false, "Erro interno no motor Rust.".to_string(), cwd));
    string_to_jstr(
        &mut env,
        json!({ "ok": out.0, "output": out.1, "cwd": out.2 }).to_string(),
    )
}

#[no_mangle]
pub extern "system" fn Java_com_gemai_studio_NativeCore_callGemini<'a>(
    mut env: JNIEnv<'a>,
    _cls: JClass<'a>,
    api_key: JString<'a>,
    model: JString<'a>,
    system_instruction: JString<'a>,
    history_json: JString<'a>,
    workspace_dir: JString<'a>,
    prefix_dir: JString<'a>,
    env_json: JString<'a>,
    bridge_obj: JObject<'a>,
) -> jstring {
    let key = jstr_to_string(&mut env, api_key);
    let mdl = jstr_to_string(&mut env, model);
    let sys = jstr_to_string(&mut env, system_instruction);
    let hist = jstr_to_string(&mut env, history_json);
    let ws = jstr_to_string(&mut env, workspace_dir);
    let px = jstr_to_string(&mut env, prefix_dir);
    let ev = jstr_to_string(&mut env, env_json);
    let out = catch_unwind(AssertUnwindSafe(|| {
        let mut bridge = JniBridge {
            env: &mut env,
            obj: &bridge_obj,
        };
        call_gemini_with_tools(&key, &mdl, &sys, &hist, &ws, &px, &ev, &mut bridge)
    }))
    .unwrap_or_else(|_| Err("Erro inesperado no cliente Rust. Tente novamente.".to_string()));
    match out {
        Ok(val) => string_to_jstr(&mut env, val.to_string()),
        Err(e) => string_to_jstr(&mut env, json!({ "ok": false, "error": e }).to_string()),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_gemai_studio_NativeCore_estimateTokens(
    mut env: JNIEnv,
    _cls: JClass,
    text: JString,
) -> jstring {
    let input = jstr_to_string(&mut env, text);
    let count = catch_unwind(AssertUnwindSafe(|| estimate_tokens_count(&input))).unwrap_or(0);
    string_to_jstr(&mut env, json!({ "ok": true, "tokens": count }).to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_gemai_studio_NativeCore_computeDiff(
    mut env: JNIEnv,
    _cls: JClass,
    old_text: JString,
    new_text: JString,
    label: JString,
) -> jstring {
    let a = jstr_to_string(&mut env, old_text);
    let b = jstr_to_string(&mut env, new_text);
    let lbl = jstr_to_string(&mut env, label);
    let diff = catch_unwind(AssertUnwindSafe(|| build_unified_diff(&a, &b, &lbl)))
        .unwrap_or_else(|_| "Erro ao calcular diff no motor Rust.".to_string());
    string_to_jstr(&mut env, json!({ "ok": true, "output": diff }).to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_gemai_studio_NativeCore_searchFiles(
    mut env: JNIEnv,
    _cls: JClass,
    workspace_dir: JString,
    query: JString,
) -> jstring {
    let ws = jstr_to_string(&mut env, workspace_dir);
    let q = jstr_to_string(&mut env, query);
    let hits = catch_unwind(AssertUnwindSafe(|| search_workspace_text(Path::new(&ws), &q, 60)))
        .unwrap_or_default();
    string_to_jstr(&mut env, json!({ "ok": true, "hits": hits }).to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_gemai_studio_NativeCore_exportZip(
    mut env: JNIEnv,
    _cls: JClass,
    workspace_dir: JString,
    out_zip_path: JString,
) -> jstring {
    let ws = jstr_to_string(&mut env, workspace_dir);
    let out = jstr_to_string(&mut env, out_zip_path);
    match catch_unwind(AssertUnwindSafe(|| {
        export_workspace_zip(Path::new(&ws), Path::new(&out))
    })) {
        Ok(Ok(n)) => string_to_jstr(&mut env, json!({ "ok": true, "count": n }).to_string()),
        Ok(Err(e)) => string_to_jstr(&mut env, json!({ "ok": false, "error": e }).to_string()),
        Err(_) => string_to_jstr(&mut env, json!({ "ok": false, "error": "Erro ao gerar ZIP." }).to_string()),
    }
}
