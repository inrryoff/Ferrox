use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression;
use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::jstring;
use jni::JNIEnv;
use serde::{Deserialize, Serialize};
use serde_json::{json, Value};
use sha1::{Digest as Sha1Digest, Sha1};
use sha2::{Digest, Sha256};
use std::collections::{BTreeMap, BTreeSet};
use std::fs::{self, File, OpenOptions};
use std::io::{self, BufRead, BufReader, Cursor, Read, Write};
use std::os::unix::fs::{PermissionsExt, symlink};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Component, Path, PathBuf};
use std::process::{Command, Stdio};
use std::sync::mpsc;
use std::time::Duration;
use tar::{Archive, Builder, EntryType};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

const MAX_ARCHIVE_BYTES: u64 = 96 * 1024 * 1024;
const MAX_READ_BYTES: usize = 256 * 1024;
const MAX_TOOL_ROUNDS: usize = 16;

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

fn pkg_progress_clear(prefix: &Path) {
    let p = prefix.join("tmp/bridge.progress");
    if let Some(par) = p.parent() {
        let _ = fs::create_dir_all(par);
    }
    let _ = fs::write(p, "");
}

fn pkg_progress_log(prefix: &Path, msg: &str) {
    let p = prefix.join("tmp/bridge.progress");
    if let Some(par) = p.parent() {
        let _ = fs::create_dir_all(par);
    }
    if let Ok(mut f) = fs::OpenOptions::new().create(true).append(true).open(p) {
        let _ = writeln!(f, "{msg}");
        let _ = f.flush();
    }
}

fn pkg_lock() -> &'static std::sync::Mutex<()> {
    static LOCK: std::sync::OnceLock<std::sync::Mutex<()>> = std::sync::OnceLock::new();
    LOCK.get_or_init(|| std::sync::Mutex::new(()))
}

fn termux_mirrors() -> [&'static str; 2] {
    [
        "https://packages-cf.termux.dev/apt/termux-main",
        "https://packages.termux.dev/apt/termux-main",
    ]
}

fn termux_pkg_update(prefix: &Path) -> Result<String, String> {
    let arch = termux_arch();
    let lists_dir = prefix.join("var/lib/apt/lists");
    fs::create_dir_all(&lists_dir).map_err(|e| e.to_string())?;
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(15))
        .timeout_read(Duration::from_secs(30))
        .build();
    let mut last_err = String::new();
    let mut text = String::new();
    for base in termux_mirrors() {
        let gz_url = format!("{base}/dists/stable/main/binary-{arch}/Packages.gz");
        let host = base.trim_start_matches("https://").split('/').next().unwrap_or(base);
        pkg_progress_log(prefix, &format!("Atualizando indice via {host}..."));
        match agent.get(&gz_url).call() {
            Ok(resp) => {
                let mut gz_bytes = Vec::new();
                if resp.into_reader().take(MAX_ARCHIVE_BYTES).read_to_end(&mut gz_bytes).is_ok() {
                    let mut dec = GzDecoder::new(&gz_bytes[..]);
                    let mut out = String::new();
                    if dec.read_to_string(&mut out).is_ok() && !out.is_empty() {
                        text = out;
                        break;
                    }
                }
            }
            Err(e) => last_err = e.to_string(),
        }
    }
    if text.is_empty() {
        return Err(format!("Sem conexao com repositorio Termux ({last_err})."));
    }
    let count = parse_apt_packages_index(&text).len();
    fs::write(lists_dir.join("Packages"), &text).map_err(|e| e.to_string())?;
    Ok(format!("Repositorio Termux ({arch}) atualizado: {count} pacotes indexados."))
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
    let tmp_tar_path = prefix.join("tmp/ferrox_deb_extract.tar");
    if let Some(par) = tmp_tar_path.parent() { let _ = fs::create_dir_all(par); }
    let reader: Box<dyn Read + '_> = if data_name.ends_with(".xz") {
        let mut cursor = Cursor::new(payload);
        {
            let mut out_f = File::create(&tmp_tar_path)
                .map_err(|e| format!("Falha criando buffer temporario .tar: {e}"))?;
            let mut bw = std::io::BufWriter::new(&mut out_f);
            let dec_res = lzma_rs::xz_decompress(&mut cursor, &mut bw);
            let _ = bw.flush();
            if let Err(e) = dec_res {
                let _ = fs::remove_file(&tmp_tar_path);
                return Err(format!("Falha ao descompactar data.tar.xz: {e}"));
            }
        }
        let in_f = File::open(&tmp_tar_path)
            .map_err(|e| format!("Falha abrindo buffer .tar: {e}"))?;
        Box::new(std::io::BufReader::new(in_f))
    } else if data_name.ends_with(".gz") {
        Box::new(GzDecoder::new(payload))
    } else if data_name == "data.tar" {
        Box::new(Cursor::new(payload))
    } else {
        return Err(format!("Formato nao suportado no .deb: {data_name}"));
    };
    let mut archive = Archive::new(reader);
    let mut installed_files = Vec::new();
    let mut elf_bins = 0usize;
    let mut total_unpacked = 0u64;

    let entries = archive.entries().map_err(|e| e.to_string())?;
    for entry in entries {
        let e = entry.map_err(|e| e.to_string())?;
        let etype = e.header().entry_type();
        let hdr_mode = e.header().mode().unwrap_or(0o644);
        let raw_p = e.path().map_err(|err| err.to_string())?.to_string_lossy().replace('\\', "/");
        let stripped = raw_p
            .trim_start_matches("./")
            .trim_start_matches('/')
            .trim_start_matches("data/data/com.termux/files/usr/")
            .trim_start_matches("data/data/com.termux/files/usr")
            .to_string();
        if stripped.is_empty() || stripped == "." { continue; }
        let dst = safe_dest_join(prefix, &stripped)?;
        if etype.is_symlink() {
            if let Ok(Some(link_target)) = e.link_name() {
                let raw_t = link_target.to_string_lossy().to_string();
                let fixed_t = if let Some(rest) = raw_t.strip_prefix("/data/data/com.termux/files/usr/") {
                    prefix.join(rest).to_string_lossy().to_string()
                } else { raw_t };
                if let Some(parent) = dst.parent() { let _ = fs::create_dir_all(parent); }
                let _ = fs::remove_file(&dst);
                if symlink(&fixed_t, &dst).is_ok() { installed_files.push(stripped); }
            }
            continue;
        }
        if etype.is_hard_link() { continue; }
        if etype.is_dir() {
            fs::create_dir_all(&dst).map_err(|err| err.to_string())?;
        } else if etype == EntryType::Regular {
            total_unpacked = total_unpacked.saturating_add(e.size());
            if total_unpacked > MAX_ARCHIVE_BYTES { return Err("Pacote excede o limite de seguranca (48 MB).".to_string()); }
            if let Some(parent) = dst.parent() { fs::create_dir_all(parent).map_err(|err| err.to_string())?; }
            let mut buf = Vec::new();
            e.take(MAX_ARCHIVE_BYTES).read_to_end(&mut buf).map_err(|err| err.to_string())?;
            let is_elf = buf.starts_with(b"\x7fELF");
            if is_elf && stripped.starts_with("bin/") { elf_bins += 1; }
            if !is_elf && buf.len() <= 512 * 1024 && !buf.contains(&0) {
                if let Ok(text) = String::from_utf8(buf.clone()) {
                    let old_p = "/data/data/com.termux/files/usr";
                    if text.contains(old_p) {
                        let new_p = prefix.to_string_lossy();
                        buf = text.replace(old_p, &new_p).into_bytes();
                    }
                }
            }
            fs::write(&dst, &buf).map_err(|err| err.to_string())?;
            let should_exec = stripped.starts_with("bin/") || stripped.starts_with("libexec/") || is_elf || buf.starts_with(b"#!") || (hdr_mode & 0o111 != 0);
            let _ = fs::set_permissions(&dst, fs::Permissions::from_mode(if should_exec { 0o755 } else { 0o644 }));
            installed_files.push(stripped);
        }
    }

    let _ = fs::remove_file(&tmp_tar_path);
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
            let no_deps = args.iter().any(|a| a == "--no-deps");
            let targets: Vec<String> = args.iter().skip(1).filter(|a| !a.starts_with('-')).cloned().collect();
            if targets.is_empty() { return (false, "Uso: pkg install <pacote>".to_string()); }
            let Ok(_guard) = pkg_lock().try_lock() else {
                return (false, "Outra operacao pkg esta em andamento. Aguarde concluir e tente de novo.".to_string());
            };
            pkg_progress_clear(prefix);
            if !prefix.join("var/lib/apt/lists/Packages").exists() {
                if let Err(e) = termux_pkg_update(prefix) {
                    return (false, e);
                }
            }
            let list = match load_cached_packages(prefix) { Ok(l) => l, Err(e) => return (false, e) };
            let mut status_map = read_dpkg_status(prefix);
            let mut install_queue: Vec<String> = Vec::new();
            let mut visited: BTreeSet<String> = BTreeSet::new();
            fn enqueue_with_deps(
                name: &str, list: &[AptPkgMeta], status_map: &BTreeMap<String, Value>,
                visited: &mut BTreeSet<String>, queue: &mut Vec<String>, is_root: bool, no_deps: bool,
            ) -> Result<(), String> {
                if !visited.insert(name.to_string()) || queue.len() >= 18 { return Ok(()); }
                let Some(meta) = list.iter().find(|p| p.name == name) else {
                    if is_root { return Err(format!("Pacote '{name}' nao encontrado. Rode `pkg search {name}`.")); }
                    return Ok(());
                };
                if !is_root && status_map.contains_key(name) { return Ok(()); }
                if !no_deps && !meta.depends.is_empty() {
                    for clause in meta.depends.split(',') {
                        let first_alt = clause.split('|').next().unwrap_or("").trim();
                        let dep_name = first_alt.split(|c: char| c == '(' || c == ':' || c.is_whitespace()).next().unwrap_or("").trim();
                        if !dep_name.is_empty() && !matches!(dep_name, "dpkg" | "dash" | "termux-licenses" | "command-not-found" | "resolv-conf") {
                            let _ = enqueue_with_deps(dep_name, list, status_map, visited, queue, false, false);
                        }
                    }
                }
                queue.push(meta.name.clone());
                Ok(())
            }
            for t in &targets {
                if let Err(e) = enqueue_with_deps(t, &list, &status_map, &mut visited, &mut install_queue, true, no_deps) {
                    return (false, e);
                }
            }
            let total = install_queue.len();
            pkg_progress_log(prefix, &format!("Fila ({total} pacote(s)): {}", install_queue.join(", ")));
            let agent = ureq::AgentBuilder::new()
                .timeout_connect(Duration::from_secs(15))
                .timeout_read(Duration::from_secs(35))
                .build();
            let mut reports = Vec::new();
            for (idx, pkg_name) in install_queue.iter().enumerate() {
                let Some(meta) = list.iter().find(|p| p.name == *pkg_name) else { continue };
                let step = format!("[{}/{total}]", idx + 1);
                let kb = (meta.size_bytes / 1024).max(1);
                pkg_progress_log(prefix, &format!("{step} Baixando {pkg_name} ({kb} KB)..."));
                let mut deb_bytes = Vec::new();
                let mut last_err = String::new();
                for base in termux_mirrors() {
                    let url = format!("{base}/{}", meta.filename);
                    match agent.get(&url).call() {
                        Ok(resp) => {
                            let mut tmp = Vec::new();
                            match resp.into_reader().take(MAX_ARCHIVE_BYTES).read_to_end(&mut tmp) {
                                Ok(_) if !tmp.is_empty() => {
                                    if (tmp.len() as u64) >= MAX_ARCHIVE_BYTES {
                                        return (false, format!("{pkg_name} excede o limite de {} MB.", MAX_ARCHIVE_BYTES / (1024 * 1024)));
                                    }
                                    deb_bytes = tmp;
                                    break;
                                }
                                Ok(_) => last_err = "Resposta vazia.".to_string(),
                                Err(e) => last_err = e.to_string(),
                            }
                        }
                        Err(e) => last_err = e.to_string(),
                    }
                }
                if deb_bytes.is_empty() {
                    return (false, format!("Falha ao baixar {pkg_name}: {last_err}"));
                }
                let digest = hex::encode(Sha256::digest(&deb_bytes));
                if !meta.sha256.is_empty() && digest != meta.sha256 {
                    return (false, format!("SHA256 invalido para {pkg_name}."));
                }
                pkg_progress_log(prefix, &format!("{step} Extraindo {pkg_name}..."));
                match unpack_deb_into_prefix(&deb_bytes, prefix) {
                    Ok((files, elf_bins)) => {
                        let count = files.len();
                        status_map.insert(meta.name.clone(), json!({ "version": meta.version, "files": files, "elfBins": elf_bins }));
                        let _ = write_dpkg_status(prefix, &status_map);
                        let line = format!("Instalado: {} ({}) · {count} arq", meta.name, meta.version);
                        pkg_progress_log(prefix, &format!("{step} {line}"));
                        reports.push(line);
                    }
                    Err(e) => return (false, format!("Erro extraindo {pkg_name}: {e}")),
                }
            }
            (true, reports.join("\n"))
        }
        "bootstrap" => run_bootstrap_command(prefix, &args[1..]),
        other => (
            false,
            format!("Subcomando '{other}' desconhecido. Use: bootstrap, update, search, show, install, list-installed ou remove."),
        ),
    }
}

// =========================================================================
// Core Command Runner (Rust archives/grep/pkg + real /system/bin/sh PTY env)
// =========================================================================


// =========================================================================
// Ferrox Native Git Engine (Pure Rust + GitHub HTTPS / Git Data API)
// =========================================================================
#[derive(Debug, Clone, Default, Serialize, Deserialize)]
struct FerroxGitConfig {
    #[serde(default)]
    remote_name: String,
    #[serde(default)]
    remote_url: String,
    #[serde(default)]
    owner: String,
    #[serde(default)]
    repo: String,
    #[serde(default)]
    branch: String,
    #[serde(default)]
    author_name: String,
    #[serde(default)]
    author_email: String,
}

#[derive(Debug, Clone, Serialize, Deserialize)]
struct FerroxGitCommit {
    sha: String,
    message: String,
    author: String,
    timestamp: u64,
    files: BTreeMap<String, String>,
}

fn base64_encode(input: &[u8]) -> String {
    const TABLE: &[u8; 64] = b"ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    let mut out = String::with_capacity(((input.len() + 2) / 3) * 4);
    let mut i = 0;
    while i < input.len() {
        let b0 = input[i];
        let b1 = if i + 1 < input.len() { input[i + 1] } else { 0 };
        let b2 = if i + 2 < input.len() { input[i + 2] } else { 0 };
        let triple = ((b0 as u32) << 16) | ((b1 as u32) << 8) | (b2 as u32);
        out.push(TABLE[((triple >> 18) & 0x3f) as usize] as char);
        out.push(TABLE[((triple >> 12) & 0x3f) as usize] as char);
        if i + 1 < input.len() {
            out.push(TABLE[((triple >> 6) & 0x3f) as usize] as char);
        } else {
            out.push('=');
        }
        if i + 2 < input.len() {
            out.push(TABLE[(triple & 0x3f) as usize] as char);
        } else {
            out.push('=');
        }
        i += 3;
    }
    out
}

fn git_blob_sha1(data: &[u8]) -> String {
    let header = format!("blob {}\0", data.len());
    let mut hasher = Sha1::new();
    hasher.update(header.as_bytes());
    hasher.update(data);
    hex::encode(hasher.finalize())
}

fn unix_now_secs() -> u64 {
    std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(0)
}

fn parse_github_repo(raw: &str) -> Option<(String, String, String)> {
    let trimmed = raw.trim().trim_end_matches('/');
    let path_part = if let Some(rest) = trimmed.strip_prefix("git@github.com:") {
        rest
    } else if let Some(rest) = trimmed.strip_prefix("https://github.com/") {
        rest
    } else if let Some(rest) = trimmed.strip_prefix("http://github.com/") {
        rest
    } else if !trimmed.contains("://") && !trimmed.contains('@') && trimmed.split('/').count() == 2 {
        trimmed
    } else {
        return None;
    };
    let clean = path_part.strip_suffix(".git").unwrap_or(path_part);
    let mut parts = clean.split('/').filter(|s| !s.is_empty());
    let owner = parts.next()?.to_string();
    let repo = parts.next()?.to_string();
    if owner.is_empty() || repo.is_empty() {
        return None;
    }
    let https = format!("https://github.com/{owner}/{repo}.git");
    Some((owner, repo, https))
}

fn git_meta_dir(repo_dir: &Path) -> PathBuf {
    repo_dir.join(".ferrox_git")
}

fn load_git_config(repo_dir: &Path) -> FerroxGitConfig {
    let path = git_meta_dir(repo_dir).join("config.json");
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str::<FerroxGitConfig>(&s).ok())
        .unwrap_or_else(|| FerroxGitConfig {
            remote_name: "origin".to_string(),
            remote_url: String::new(),
            owner: String::new(),
            repo: String::new(),
            branch: "main".to_string(),
            author_name: "Ferrox Developer".to_string(),
            author_email: "dev@ferrox.local".to_string(),
        })
}

fn save_git_config(repo_dir: &Path, cfg: &FerroxGitConfig) -> Result<(), String> {
    let meta = git_meta_dir(repo_dir);
    fs::create_dir_all(&meta).map_err(|e| e.to_string())?;
    let body = serde_json::to_string_pretty(cfg).map_err(|e| e.to_string())?;
    fs::write(meta.join("config.json"), body).map_err(|e| e.to_string())?;
    let dot_git = repo_dir.join(".git");
    let _ = fs::create_dir_all(&dot_git);
    let branch = if cfg.branch.trim().is_empty() { "main" } else { cfg.branch.trim() };
    let _ = fs::write(dot_git.join("HEAD"), format!("ref: refs/heads/{branch}\n"));
    Ok(())
}

fn load_git_map(path: &Path) -> BTreeMap<String, String> {
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str::<BTreeMap<String, String>>(&s).ok())
        .unwrap_or_default()
}

fn save_git_map(path: &Path, map: &BTreeMap<String, String>) -> Result<(), String> {
    if let Some(p) = path.parent() {
        let _ = fs::create_dir_all(p);
    }
    let body = serde_json::to_string_pretty(map).map_err(|e| e.to_string())?;
    fs::write(path, body).map_err(|e| e.to_string())
}

fn load_git_staged(repo_dir: &Path) -> BTreeSet<String> {
    let path = git_meta_dir(repo_dir).join("staged.json");
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str::<Vec<String>>(&s).ok())
        .map(|v| v.into_iter().collect())
        .unwrap_or_default()
}

fn save_git_staged(repo_dir: &Path, staged: &BTreeSet<String>) -> Result<(), String> {
    let meta = git_meta_dir(repo_dir);
    fs::create_dir_all(&meta).map_err(|e| e.to_string())?;
    let list: Vec<&String> = staged.iter().collect();
    let body = serde_json::to_string_pretty(&list).map_err(|e| e.to_string())?;
    fs::write(meta.join("staged.json"), body).map_err(|e| e.to_string())
}

fn load_git_commits(repo_dir: &Path) -> Vec<FerroxGitCommit> {
    let path = git_meta_dir(repo_dir).join("commits.json");
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str::<Vec<FerroxGitCommit>>(&s).ok())
        .unwrap_or_default()
}

fn save_git_commits(repo_dir: &Path, commits: &[FerroxGitCommit]) -> Result<(), String> {
    let meta = git_meta_dir(repo_dir);
    fs::create_dir_all(&meta).map_err(|e| e.to_string())?;
    let body = serde_json::to_string_pretty(commits).map_err(|e| e.to_string())?;
    fs::write(meta.join("commits.json"), body).map_err(|e| e.to_string())
}

fn is_git_ignored_rel(rel: &str) -> bool {
    let parts: Vec<&str> = rel.split('/').collect();
    for p in parts {
        if matches!(
            p,
            ".git"
                | ".ferrox_git"
                | ".gemai_git"
                | ".prefix"
                | "node_modules"
                | "target"
                | ".gradle"
                | "build"
                | ".ferrox_shrc"
                | ".gemai_shrc"
        ) {
            return true;
        }
    }
    false
}

fn scan_repo_hashes(repo_dir: &Path) -> BTreeMap<String, String> {
    let mut raw_list = Vec::new();
    collect_files_recursive(repo_dir, repo_dir, &mut raw_list, false);
    let mut map = BTreeMap::new();
    for (rel, abs) in raw_list {
        if is_git_ignored_rel(&rel) {
            continue;
        }
        if let Ok(bytes) = fs::read(&abs) {
            map.insert(rel, git_blob_sha1(&bytes));
        }
    }
    map
}

fn github_token_from_env(env_map: &BTreeMap<String, String>) -> Option<String> {
    env_map
        .get("OAUTH_GITHUB_ACCESS_TOKEN")
        .or_else(|| env_map.get("GITHUB_TOKEN"))
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
}

fn github_api_get(url: &str, token: Option<&str>) -> Result<Value, String> {
    let mut req = ureq::get(url)
        .timeout(Duration::from_secs(30))
        .set("Accept", "application/vnd.github+json")
        .set("User-Agent", "Ferrox-Android-IDE/0.1.0");
    if let Some(tok) = token {
        req = req.set("Authorization", &format!("Bearer {tok}"));
    }
    match req.call() {
        Ok(resp) => resp.into_json::<Value>().map_err(|e| format!("Resposta GitHub invalida: {e}")),
        Err(ureq::Error::Status(code, resp)) => {
            let txt = resp.into_string().unwrap_or_default();
            Err(format!("GitHub HTTP {code}: {}", txt.chars().take(220).collect::<String>()))
        }
        Err(e) => Err(format!("Falha de rede no GitHub: {e}")),
    }
}

fn github_api_json(method: &str, url: &str, token: &str, body: &Value) -> Result<Value, String> {
    let req = match method {
        "POST" => ureq::post(url),
        "PATCH" => ureq::request("PATCH", url),
        "PUT" => ureq::put(url),
        _ => ureq::post(url),
    }
    .timeout(Duration::from_secs(40))
    .set("Accept", "application/vnd.github+json")
    .set("User-Agent", "Ferrox-Android-IDE/0.1.0")
    .set("Authorization", &format!("Bearer {token}"));
    match req.send_json(body.clone()) {
        Ok(resp) => resp.into_json::<Value>().map_err(|e| format!("Resposta JSON invalida: {e}")),
        Err(ureq::Error::Status(code, resp)) => {
            let txt = resp.into_string().unwrap_or_default();
            Err(format!("GitHub HTTP {code}: {}", txt.chars().take(260).collect::<String>()))
        }
        Err(e) => Err(format!("Falha de rede no GitHub: {e}")),
    }
}

fn download_github_tarball(
    owner: &str,
    repo: &str,
    branch: &str,
    token: Option<&str>,
) -> Result<Vec<u8>, String> {
    let url = format!("https://api.github.com/repos/{owner}/{repo}/tarball/{branch}");
    let mut req = ureq::get(&url)
        .timeout(Duration::from_secs(60))
        .set("Accept", "application/vnd.github+json")
        .set("User-Agent", "Ferrox-Android-IDE/0.1.0");
    if let Some(tok) = token {
        req = req.set("Authorization", &format!("Bearer {tok}"));
    }
    match req.call() {
        Ok(resp) => {
            let mut bytes = Vec::new();
            resp.into_reader()
                .take(MAX_ARCHIVE_BYTES + 1)
                .read_to_end(&mut bytes)
                .map_err(|e| format!("Erro lendo tarball: {e}"))?;
            if bytes.len() as u64 > MAX_ARCHIVE_BYTES {
                return Err("Repositorio excede limite de download (48 MB).".to_string());
            }
            Ok(bytes)
        }
        Err(ureq::Error::Status(code, resp)) => {
            let txt = resp.into_string().unwrap_or_default();
            Err(format!("Erro ao baixar repo (HTTP {code}): {}", txt.chars().take(200).collect::<String>()))
        }
        Err(e) => Err(format!("Falha de conexao ao baixar repo: {e}")),
    }
}

fn unpack_github_tarball(tar_gz_bytes: &[u8], dest_dir: &Path) -> Result<usize, String> {
    fs::create_dir_all(dest_dir).map_err(|e| e.to_string())?;
    let dec = GzDecoder::new(tar_gz_bytes);
    let mut archive = Archive::new(dec);
    let mut count = 0usize;
    let mut total = 0u64;
    let entries = archive.entries().map_err(|e| format!("Tarball invalido: {e}"))?;
    for entry_res in entries {
        let mut entry = entry_res.map_err(|e| e.to_string())?;
        let raw_path = entry.path().map_err(|e| e.to_string())?.to_string_lossy().to_string();
        let stripped = match raw_path.split_once('/') {
            Some((_, rest)) if !rest.is_empty() => rest,
            _ => continue,
        };
        if stripped.is_empty() || stripped == "." {
            continue;
        }
        if !entry.header().entry_type().is_file() {
            if entry.header().entry_type().is_dir() {
                if let Ok(dst) = safe_dest_join(dest_dir, stripped) {
                    let _ = fs::create_dir_all(dst);
                }
            }
            continue;
        }
        total = total.saturating_add(entry.size());
        if total > MAX_ARCHIVE_BYTES {
            return Err("Conteudo excede limite de 48 MB.".to_string());
        }
        let dst = safe_dest_join(dest_dir, stripped)?;
        if let Some(parent) = dst.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let mut out_f = File::create(&dst).map_err(|e| e.to_string())?;
        io::copy(&mut entry, &mut out_f).map_err(|e| e.to_string())?;
        count += 1;
    }
    Ok(count)
}

fn find_git_repo_root(workspace_root: &Path, cwd_rel: &str) -> (PathBuf, String) {
    let mut rel_parts: Vec<&str> = cwd_rel.split('/').filter(|s| !s.is_empty()).collect();
    loop {
        let cand = if rel_parts.is_empty() {
            workspace_root.to_path_buf()
        } else {
            let mut p = workspace_root.to_path_buf();
            for part in &rel_parts {
                p.push(part);
            }
            p
        };
        if git_meta_dir(&cand).exists() || cand.join(".git").exists() {
            return (cand, rel_parts.join("/"));
        }
        if rel_parts.is_empty() {
            break;
        }
        rel_parts.pop();
    }
    let work = resolve_confined(workspace_root, cwd_rel, "", true)
        .map(|(p, r)| (p, path_to_rel_string(&r)))
        .unwrap_or_else(|_| (workspace_root.to_path_buf(), cwd_rel.to_string()));
    work
}

fn run_git_command(
    workspace_root: &Path,
    cwd_rel: &str,
    args: &[String],
    env_map: &BTreeMap<String, String>,
) -> (bool, String, String) {
    if args.is_empty() || args[0] == "help" || args[0] == "--help" {
        return (
            true,
            "Ferrox Git (nativo Rust)\nSubcomandos: init, status, add, commit, log, branch, remote, config, clone, pull, push\nAuth: conecta GitHub via Configuracoes -> GitHub Device Flow ou secret GITHUB_TOKEN."
                .to_string(),
            cwd_rel.to_string(),
        );
    }
    if args[0] == "--version" || args[0] == "-v" {
        return (true, "git version 2.47.0 (Ferrox Rust native)".to_string(), cwd_rel.to_string());
    }

    let sub = args[0].as_str();
    let rest = &args[1..];
    let (repo_dir, _repo_rel) = find_git_repo_root(workspace_root, cwd_rel);

    match sub {
        "init" => {
            let target_dir = resolve_confined(workspace_root, cwd_rel, "", false)
                .map(|(p, _)| p)
                .unwrap_or_else(|_| workspace_root.to_path_buf());
            let mut branch = "main".to_string();
            let mut i = 0;
            while i < rest.len() {
                if (rest[i] == "-b" || rest[i] == "--initial-branch") && i + 1 < rest.len() {
                    branch = rest[i + 1].clone();
                    i += 2;
                } else {
                    i += 1;
                }
            }
            let mut cfg = load_git_config(&target_dir);
            cfg.branch = branch.clone();
            match save_git_config(&target_dir, &cfg) {
                Ok(_) => (
                    true,
                    format!("Repositorio Git inicializado (branch: {branch}) em {}", target_dir.display()),
                    cwd_rel.to_string(),
                ),
                Err(e) => (false, e, cwd_rel.to_string()),
            }
        }
        "config" => {
            if !git_meta_dir(&repo_dir).exists() {
                let _ = save_git_config(&repo_dir, &load_git_config(&repo_dir));
            }
            let mut cfg = load_git_config(&repo_dir);
            let pos: Vec<&String> = rest.iter().filter(|a| !a.starts_with('-')).collect();
            if pos.is_empty() {
                return (
                    true,
                    format!("user.name={}\nuser.email={}", cfg.author_name, cfg.author_email),
                    cwd_rel.to_string(),
                );
            }
            let key = pos[0].as_str();
            if let Some(val) = pos.get(1) {
                match key {
                    "user.name" => cfg.author_name = (*val).clone(),
                    "user.email" => cfg.author_email = (*val).clone(),
                    _ => return (false, format!("Chave nao suportada: {key}"), cwd_rel.to_string()),
                }
                match save_git_config(&repo_dir, &cfg) {
                    Ok(_) => (true, format!("{key} = {val}"), cwd_rel.to_string()),
                    Err(e) => (false, e, cwd_rel.to_string()),
                }
            } else {
                let v = match key {
                    "user.name" => cfg.author_name,
                    "user.email" => cfg.author_email,
                    _ => String::new(),
                };
                (true, v, cwd_rel.to_string())
            }
        }
        "branch" => {
            let mut cfg = load_git_config(&repo_dir);
            let cur = if cfg.branch.is_empty() { "main".to_string() } else { cfg.branch.clone() };
            let target = rest.iter().find(|a| !a.starts_with('-'));
            if let Some(new_b) = target {
                cfg.branch = new_b.clone();
                match save_git_config(&repo_dir, &cfg) {
                    Ok(_) => (true, format!("Branch ativo alterado para: {new_b}"), cwd_rel.to_string()),
                    Err(e) => (false, e, cwd_rel.to_string()),
                }
            } else {
                (true, format!("* {cur}"), cwd_rel.to_string())
            }
        }
        "remote" => {
            let mut cfg = load_git_config(&repo_dir);
            if rest.is_empty() || rest[0] == "-v" {
                if cfg.remote_url.is_empty() {
                    return (true, "(nenhum remote configurado)".to_string(), cwd_rel.to_string());
                }
                return (
                    true,
                    format!(
                        "{}\t{} (fetch)\n{}\t{} (push)",
                        cfg.remote_name, cfg.remote_url, cfg.remote_name, cfg.remote_url
                    ),
                    cwd_rel.to_string(),
                );
            }
            if (rest[0] == "add" || rest[0] == "set-url") && rest.len() >= 3 {
                let rname = rest[1].clone();
                let url = rest[2].clone();
                let Some((owner, repo, https)) = parse_github_repo(&url) else {
                    return (
                        false,
                        "Informe uma URL GitHub valida (https://github.com/usuario/repo.git ou git@github.com:usuario/repo.git)."
                            .to_string(),
                        cwd_rel.to_string(),
                    );
                };
                cfg.remote_name = rname;
                cfg.remote_url = https.clone();
                cfg.owner = owner;
                cfg.repo = repo;
                match save_git_config(&repo_dir, &cfg) {
                    Ok(_) => (true, format!("Remote '{}' -> {https}", cfg.remote_name), cwd_rel.to_string()),
                    Err(e) => (false, e, cwd_rel.to_string()),
                }
            } else if rest[0] == "get-url" {
                if cfg.remote_url.is_empty() {
                    (false, "Remote nao configurado.".to_string(), cwd_rel.to_string())
                } else {
                    (true, cfg.remote_url, cwd_rel.to_string())
                }
            } else {
                (false, "Uso: git remote [-v | add origin <url> | set-url origin <url>]".to_string(), cwd_rel.to_string())
            }
        }
        "status" => {
            if !git_meta_dir(&repo_dir).exists() && !repo_dir.join(".git").exists() {
                return (
                    false,
                    "Nao e um repositorio git. Use 'git init' ou 'git clone <url>'."
                        .to_string(),
                    cwd_rel.to_string(),
                );
            }
            let cfg = load_git_config(&repo_dir);
            let branch = if cfg.branch.is_empty() { "main" } else { &cfg.branch };
            let cur = scan_repo_hashes(&repo_dir);
            let synced = load_git_map(&git_meta_dir(&repo_dir).join("last_synced.json"));
            let staged = load_git_staged(&repo_dir);

            let mut staged_list = Vec::new();
            let mut modified_list = Vec::new();
            let mut untracked_list = Vec::new();
            let mut deleted_list = Vec::new();

            for (path, sha) in &cur {
                let in_synced = synced.get(path);
                if staged.contains(path) {
                    staged_list.push(path.clone());
                } else if let Some(prev_sha) = in_synced {
                    if prev_sha != sha {
                        modified_list.push(path.clone());
                    }
                } else {
                    untracked_list.push(path.clone());
                }
            }
            for old_path in synced.keys() {
                if !cur.contains_key(old_path) {
                    deleted_list.push(old_path.clone());
                }
            }

            let mut lines = vec![format!("On branch {branch}")];
            if !cfg.owner.is_empty() {
                lines.push(format!("Remote: https://github.com/{}/{}.git", cfg.owner, cfg.repo));
            }
            if !staged_list.is_empty() {
                lines.push("\nChanges to be committed:".to_string());
                for f in &staged_list {
                    lines.push(format!("  staged:     {f}"));
                }
            }
            if !modified_list.is_empty() || !deleted_list.is_empty() {
                lines.push("\nChanges not staged for commit:".to_string());
                for f in &modified_list {
                    lines.push(format!("  modified:   {f}"));
                }
                for f in &deleted_list {
                    lines.push(format!("  deleted:    {f}"));
                }
            }
            if !untracked_list.is_empty() {
                lines.push("\nUntracked files:".to_string());
                for f in untracked_list.iter().take(40) {
                    lines.push(format!("  ?? {f}"));
                }
                if untracked_list.len() > 40 {
                    lines.push(format!("  ... +{} arquivo(s)", untracked_list.len() - 40));
                }
            }
            if staged_list.is_empty() && modified_list.is_empty() && untracked_list.is_empty() && deleted_list.is_empty() {
                lines.push("nothing to commit, working tree clean".to_string());
            }
            (true, lines.join("\n"), cwd_rel.to_string())
        }
        "add" => {
            if !git_meta_dir(&repo_dir).exists() {
                let _ = save_git_config(&repo_dir, &load_git_config(&repo_dir));
            }
            if rest.is_empty() {
                return (false, "Uso: git add <. | -A | caminho>".to_string(), cwd_rel.to_string());
            }
            let cur = scan_repo_hashes(&repo_dir);
            let mut staged = load_git_staged(&repo_dir);
            let mut count = 0usize;
            let add_all = rest.iter().any(|a| a == "." || a == "-A" || a == "--all");
            if add_all {
                for k in cur.keys() {
                    if staged.insert(k.clone()) {
                        count += 1;
                    }
                }
            } else {
                for target in rest {
                    if target.starts_with('-') {
                        continue;
                    }
                    let clean_t = target.trim_start_matches("./").trim_end_matches('/');
                    for k in cur.keys() {
                        if k == clean_t || k.starts_with(&format!("{clean_t}/")) {
                            if staged.insert(k.clone()) {
                                count += 1;
                            }
                        }
                    }
                }
            }
            match save_git_staged(&repo_dir, &staged) {
                Ok(_) => (true, format!("Prepared {count} file(s) ({} staged total).", staged.len()), cwd_rel.to_string()),
                Err(e) => (false, e, cwd_rel.to_string()),
            }
        }
        "commit" => {
            let mut msg = String::new();
            let mut all_tracked = false;
            let mut i = 0;
            while i < rest.len() {
                if rest[i] == "-m" && i + 1 < rest.len() {
                    msg = rest[i + 1].clone();
                    i += 2;
                } else if rest[i] == "-am" && i + 1 < rest.len() {
                    all_tracked = true;
                    msg = rest[i + 1].clone();
                    i += 2;
                } else if rest[i] == "-a" || rest[i] == "--all" {
                    all_tracked = true;
                    i += 1;
                } else {
                    i += 1;
                }
            }
            if msg.trim().is_empty() {
                return (false, "Uso: git commit -m \"Sua mensagem\"".to_string(), cwd_rel.to_string());
            }
            if !git_meta_dir(&repo_dir).exists() {
                let _ = save_git_config(&repo_dir, &load_git_config(&repo_dir));
            }
            let cfg = load_git_config(&repo_dir);
            let cur = scan_repo_hashes(&repo_dir);
            let mut staged = load_git_staged(&repo_dir);
            if all_tracked || staged.is_empty() {
                for k in cur.keys() {
                    staged.insert(k.clone());
                }
            }
            let mut hasher = Sha1::new();
            hasher.update(msg.as_bytes());
            hasher.update(unix_now_secs().to_string().as_bytes());
            for k in &staged {
                hasher.update(k.as_bytes());
                if let Some(h) = cur.get(k) {
                    hasher.update(h.as_bytes());
                }
            }
            let commit_sha = hex::encode(hasher.finalize());
            let short_sha = &commit_sha[..7];
            let mut commits = load_git_commits(&repo_dir);
            commits.push(FerroxGitCommit {
                sha: commit_sha.clone(),
                message: msg.clone(),
                author: format!("{} <{}>", cfg.author_name, cfg.author_email),
                timestamp: unix_now_secs(),
                files: cur,
            });
            if let Err(e) = save_git_commits(&repo_dir, &commits) {
                return (false, e, cwd_rel.to_string());
            }
            let _ = save_git_staged(&repo_dir, &BTreeSet::new());
            let branch = if cfg.branch.is_empty() { "main" } else { &cfg.branch };
            (true, format!("[{branch} {short_sha}] {msg}"), cwd_rel.to_string())
        }
        "log" => {
            let commits = load_git_commits(&repo_dir);
            if commits.is_empty() {
                return (true, "Nenhum commit local ainda.".to_string(), cwd_rel.to_string());
            }
            let mut out = Vec::new();
            for c in commits.iter().rev().take(15) {
                out.push(format!("commit {}\nAuthor: {}\n\n    {}\n", c.sha, c.author, c.message));
            }
            (true, out.join("\n"), cwd_rel.to_string())
        }
        "clone" => {
            let mut url_arg: Option<String> = None;
            let mut dir_arg: Option<String> = None;
            let mut branch_arg: Option<String> = None;
            let mut i = 0;
            while i < rest.len() {
                if (rest[i] == "-b" || rest[i] == "--branch") && i + 1 < rest.len() {
                    branch_arg = Some(rest[i + 1].clone());
                    i += 2;
                } else if rest[i].starts_with('-') {
                    i += 1;
                } else if url_arg.is_none() {
                    url_arg = Some(rest[i].clone());
                    i += 1;
                } else if dir_arg.is_none() {
                    dir_arg = Some(rest[i].clone());
                    i += 1;
                } else {
                    i += 1;
                }
            }
            let Some(url_str) = url_arg else {
                return (false, "Uso: git clone <url-github> [pasta] [-b branch]".to_string(), cwd_rel.to_string());
            };
            let Some((owner, repo, https)) = parse_github_repo(&url_str) else {
                return (false, "Somente repositorios GitHub HTTPS/SSH sao suportados no clone nativo.".to_string(), cwd_rel.to_string());
            };
            let token = github_token_from_env(env_map);
            let branch = match branch_arg {
                Some(b) => b,
                None => {
                    let info_url = format!("https://api.github.com/repos/{owner}/{repo}");
                    github_api_get(&info_url, token.as_deref())
                        .ok()
                        .and_then(|v| v["default_branch"].as_str().map(|s| s.to_string()))
                        .unwrap_or_else(|| "main".to_string())
                }
            };
            let dest_name = dir_arg.unwrap_or_else(|| repo.clone());
            let (dest_dir, _) = match resolve_confined(workspace_root, cwd_rel, &dest_name, false) {
                Ok(v) => v,
                Err(e) => return (false, e, cwd_rel.to_string()),
            };
            let tar_bytes = match download_github_tarball(&owner, &repo, &branch, token.as_deref()) {
                Ok(b) => b,
                Err(e) => return (false, e, cwd_rel.to_string()),
            };
            let count = match unpack_github_tarball(&tar_bytes, &dest_dir) {
                Ok(c) => c,
                Err(e) => return (false, e, cwd_rel.to_string()),
            };
            let mut cfg = load_git_config(&dest_dir);
            cfg.remote_name = "origin".to_string();
            cfg.remote_url = https;
            cfg.owner = owner.clone();
            cfg.repo = repo.clone();
            cfg.branch = branch.clone();
            let _ = save_git_config(&dest_dir, &cfg);
            let hashes = scan_repo_hashes(&dest_dir);
            let _ = save_git_map(&git_meta_dir(&dest_dir).join("last_synced.json"), &hashes);
            (
                true,
                format!("Clonado {owner}/{repo} ({branch}) em '{dest_name}' ({count} arquivos)."),
                cwd_rel.to_string(),
            )
        }
        "pull" => {
            let mut cfg = load_git_config(&repo_dir);
            if cfg.owner.is_empty() || cfg.repo.is_empty() {
                if let Some(arg_url) = rest.iter().find(|a| a.contains('/') || a.contains("github.com")) {
                    if let Some((o, r, h)) = parse_github_repo(arg_url) {
                        cfg.owner = o;
                        cfg.repo = r;
                        cfg.remote_url = h;
                    }
                }
            }
            if cfg.owner.is_empty() || cfg.repo.is_empty() {
                return (false, "Remote nao configurado. Use: git remote add origin <url>".to_string(), cwd_rel.to_string());
            }
            let branch = rest.iter().rfind(|a| !a.starts_with('-') && *a != "origin")
                .cloned()
                .unwrap_or_else(|| if cfg.branch.is_empty() { "main".to_string() } else { cfg.branch.clone() });
            let token = github_token_from_env(env_map);
            let tar_bytes = match download_github_tarball(&cfg.owner, &cfg.repo, &branch, token.as_deref()) {
                Ok(b) => b,
                Err(e) => return (false, e, cwd_rel.to_string()),
            };
            let count = match unpack_github_tarball(&tar_bytes, &repo_dir) {
                Ok(c) => c,
                Err(e) => return (false, e, cwd_rel.to_string()),
            };
            cfg.branch = branch.clone();
            let _ = save_git_config(&repo_dir, &cfg);
            let hashes = scan_repo_hashes(&repo_dir);
            let _ = save_git_map(&git_meta_dir(&repo_dir).join("last_synced.json"), &hashes);
            (
                true,
                format!("Pull concluido de {}/{} ({branch}): {count} arquivos sincronizados.", cfg.owner, cfg.repo),
                cwd_rel.to_string(),
            )
        }
        "push" => {
            let Some(token) = github_token_from_env(env_map) else {
                return (
                    false,
                    "Token do GitHub ausente. Conecte sua conta em Configuracoes -> GitHub (Device Flow) ou salve GITHUB_TOKEN no Cofre."
                        .to_string(),
                    cwd_rel.to_string(),
                );
            };
            let mut cfg = load_git_config(&repo_dir);
            let pos: Vec<&String> = rest.iter().filter(|a| !a.starts_with('-')).collect();
            if let Some(first) = pos.first() {
                if first.contains("github.com") || first.contains('/') {
                    if let Some((o, r, h)) = parse_github_repo(first) {
                        cfg.owner = o;
                        cfg.repo = r;
                        cfg.remote_url = h;
                    }
                }
            }
            if cfg.owner.is_empty() || cfg.repo.is_empty() {
                return (
                    false,
                    "Remote GitHub nao configurado. Use: git remote add origin https://github.com/USUARIO/REPO.git"
                        .to_string(),
                    cwd_rel.to_string(),
                );
            }
            let branch = pos
                .get(1)
                .map(|s| (*s).clone())
                .unwrap_or_else(|| if cfg.branch.is_empty() { "main".to_string() } else { cfg.branch.clone() });

            let mut raw_files = Vec::new();
            collect_files_recursive(&repo_dir, &repo_dir, &mut raw_files, false);
            let mut local_files: Vec<(String, PathBuf, String)> = Vec::new();
            for (rel, abs) in raw_files {
                if is_git_ignored_rel(&rel) {
                    continue;
                }
                if let Ok(bytes) = fs::read(&abs) {
                    if bytes.len() > 8 * 1024 * 1024 {
                        return (false, format!("Arquivo muito grande para push via API: {rel}"), cwd_rel.to_string());
                    }
                    local_files.push((rel, abs, git_blob_sha1(&bytes)));
                }
            }
            if local_files.is_empty() {
                return (false, "Nenhum arquivo no workspace para enviar.".to_string(), cwd_rel.to_string());
            }

            let commits = load_git_commits(&repo_dir);
            let commit_msg = commits
                .last()
                .map(|c| c.message.clone())
                .unwrap_or_else(|| "Ferrox IDE sync".to_string());
            let prev_synced = load_git_map(&git_meta_dir(&repo_dir).join("last_synced.json"));

            let ref_url = format!("https://api.github.com/repos/{}/{}/git/ref/heads/{}", cfg.owner, cfg.repo, branch);
            let mut base_commit_sha = match github_api_get(&ref_url, Some(&token)) {
                Ok(v) => v["object"]["sha"].as_str().unwrap_or("").to_string(),
                Err(e) if e.contains("HTTP 404") || e.contains("HTTP 409") => String::new(),
                Err(e) => return (false, e, cwd_rel.to_string()),
            };

            // If repository is completely empty, bootstrap initial commit via Contents API
            if base_commit_sha.is_empty() {
                let (seed_rel, seed_abs, _) = &local_files[0];
                let seed_bytes = fs::read(seed_abs).map_err(|e| e.to_string()).unwrap_or_default();
                let put_url = format!(
                    "https://api.github.com/repos/{}/{}/contents/{}",
                    cfg.owner, cfg.repo, seed_rel
                );
                let body = json!({
                    "message": commit_msg,
                    "content": base64_encode(&seed_bytes),
                    "branch": branch
                });
                match github_api_json("PUT", &put_url, &token, &body) {
                    Ok(resp) => {
                        base_commit_sha = resp["commit"]["sha"].as_str().unwrap_or("").to_string();
                        if base_commit_sha.is_empty() {
                            if let Ok(rv) = github_api_get(&ref_url, Some(&token)) {
                                base_commit_sha = rv["object"]["sha"].as_str().unwrap_or("").to_string();
                            }
                        }
                    }
                    Err(e) => return (false, format!("Falha ao inicializar branch '{branch}': {e}"), cwd_rel.to_string()),
                }
            }

            if base_commit_sha.is_empty() {
                return (false, "Nao foi possivel localizar o commit base no GitHub.".to_string(), cwd_rel.to_string());
            }

            let commit_info_url = format!(
                "https://api.github.com/repos/{}/{}/git/commits/{}",
                cfg.owner, cfg.repo, base_commit_sha
            );
            let base_tree_sha = match github_api_get(&commit_info_url, Some(&token)) {
                Ok(v) => v["tree"]["sha"].as_str().unwrap_or("").to_string(),
                Err(e) => return (false, e, cwd_rel.to_string()),
            };

            let mut tree_entries = Vec::new();
            let mut uploaded = 0usize;
            let mut new_synced = BTreeMap::new();
            for (rel, abs, local_sha) in &local_files {
                new_synced.insert(rel.clone(), local_sha.clone());
                if prev_synced.get(rel) == Some(local_sha) && local_files.len() > 1 {
                    continue;
                }
                let bytes = match fs::read(abs) {
                    Ok(b) => b,
                    Err(e) => return (false, e.to_string(), cwd_rel.to_string()),
                };
                let blob_url = format!("https://api.github.com/repos/{}/{}/git/blobs", cfg.owner, cfg.repo);
                let blob_resp = match github_api_json(
                    "POST",
                    &blob_url,
                    &token,
                    &json!({
                        "content": base64_encode(&bytes),
                        "encoding": "base64"
                    }),
                ) {
                    Ok(v) => v,
                    Err(e) => return (false, format!("Erro enviando '{rel}': {e}"), cwd_rel.to_string()),
                };
                let Some(blob_sha) = blob_resp["sha"].as_str() else {
                    return (false, format!("GitHub nao retornou SHA para '{rel}'."), cwd_rel.to_string());
                };
                tree_entries.push(json!({
                    "path": rel,
                    "mode": "100644",
                    "type": "blob",
                    "sha": blob_sha
                }));
                uploaded += 1;
            }

            // Mark locally deleted files for removal in Git tree
            let current_set: BTreeSet<String> = local_files.iter().map(|(r, _, _)| r.clone()).collect();
            for old_rel in prev_synced.keys() {
                if !current_set.contains(old_rel) {
                    tree_entries.push(json!({
                        "path": old_rel,
                        "mode": "100644",
                        "type": "blob",
                        "sha": Value::Null
                    }));
                }
            }

            if tree_entries.is_empty() {
                return (true, "Tudo ja atualizado no GitHub (Everything up-to-date).".to_string(), cwd_rel.to_string());
            }

            let tree_url = format!("https://api.github.com/repos/{}/{}/git/trees", cfg.owner, cfg.repo);
            let tree_resp = match github_api_json(
                "POST",
                &tree_url,
                &token,
                &json!({
                    "base_tree": base_tree_sha,
                    "tree": tree_entries
                }),
            ) {
                Ok(v) => v,
                Err(e) => return (false, format!("Erro criando arvore Git: {e}"), cwd_rel.to_string()),
            };
            let Some(new_tree_sha) = tree_resp["sha"].as_str() else {
                return (false, "SHA da arvore Git nao retornado.".to_string(), cwd_rel.to_string());
            };

            let new_commit_url = format!("https://api.github.com/repos/{}/{}/git/commits", cfg.owner, cfg.repo);
            let new_commit_resp = match github_api_json(
                "POST",
                &new_commit_url,
                &token,
                &json!({
                    "message": commit_msg,
                    "tree": new_tree_sha,
                    "parents": [base_commit_sha]
                }),
            ) {
                Ok(v) => v,
                Err(e) => return (false, format!("Erro criando commit no GitHub: {e}"), cwd_rel.to_string()),
            };
            let Some(final_commit_sha) = new_commit_resp["sha"].as_str() else {
                return (false, "SHA do commit nao retornado.".to_string(), cwd_rel.to_string());
            };

            if let Err(e) = github_api_json(
                "PATCH",
                &ref_url,
                &token,
                &json!({
                    "sha": final_commit_sha,
                    "force": false
                }),
            ) {
                return (false, format!("Erro atualizando branch '{branch}': {e}"), cwd_rel.to_string());
            }

            cfg.branch = branch.clone();
            let _ = save_git_config(&repo_dir, &cfg);
            let _ = save_git_map(&git_meta_dir(&repo_dir).join("last_synced.json"), &new_synced);
            let _ = save_git_staged(&repo_dir, &BTreeSet::new());

            (
                true,
                format!(
                    "Push concluido -> {}/{} ({branch}) @ {} ({uploaded} arquivo(s) enviados).",
                    cfg.owner,
                    cfg.repo,
                    &final_commit_sha[..7.min(final_commit_sha.len())]
                ),
                cwd_rel.to_string(),
            )
        }
        other => (
            false,
            format!("Subcomando 'git {other}' ainda nao suportado. Disponiveis: init, status, add, commit, log, branch, remote, config, clone, pull, push."),
            cwd_rel.to_string(),
        ),
    }
}


// =========================================================================
// Ferrox Termux $PREFIX Bootstrap & Built-in Network/POSIX Helpers
// =========================================================================
fn run_bootstrap_command(prefix: &Path, args: &[String]) -> (bool, String) {
    let Ok(_guard) = pkg_lock().try_lock() else {
        return (false, "Outra operacao pkg em andamento.".to_string());
    };
    let force = args.iter().any(|a| a == "--force" || a == "-f");
    let dirs = [
        "bin",
        "etc/apt/sources.list.d",
        "etc/tls",
        "include",
        "lib",
        "libexec",
        "share/terminfo",
        "tmp",
        "var/lib/apt/lists",
        "var/lib/dpkg/info",
        "var/cache/apt/archives",
    ];
    for d in dirs {
        if let Err(e) = fs::create_dir_all(prefix.join(d)) {
            return (false, format!("Erro criando $PREFIX/{d}: {e}"));
        }
    }

    let arch = termux_arch();
    let sources_list = prefix.join("etc/apt/sources.list");
    if force || !sources_list.exists() {
        let _ = fs::write(
            &sources_list,
            "deb https://packages-cf.termux.dev/apt/termux-main stable main\n",
        );
    }

    let profile_path = prefix.join("etc/profile");
    let profile_body = format!(
        "export PREFIX=\"{p}\"\nexport TMPDIR=\"{p}/tmp\"\nexport LD_LIBRARY_PATH=\"{p}/lib\"\nexport SSL_CERT_FILE=\"{p}/etc/tls/cert.pem\"\nexport CURL_CA_BUNDLE=\"{p}/etc/tls/cert.pem\"\nexport PATH=\"{p}/bin:/system/bin:/system/xbin\"\nexport PS1='~ $ '\n",
        p = prefix.to_string_lossy()
    );
    let _ = fs::write(&profile_path, profile_body);
    let _ = fs::write(
        prefix.join("etc/motd"),
        "Ferrox Termux Bootstrap ativo ($PREFIX). Comandos nativos: git, pkg, apt, curl, wget, tar, zip, unzip, sha256sum.\n",
    );

    // Remove shims vazios antigos para nao mascarar binarios reais instalados em $PREFIX/bin
    let legacy_tools = [
        "git", "pkg", "apt", "curl", "wget", "zip", "unzip", "tar", "sha256sum", "which",
        "uname", "whoami", "bootstrap",
    ];
    for tool in legacy_tools {
        let bin_file = prefix.join("bin").join(tool);
        if let Ok(txt) = fs::read_to_string(&bin_file) {
            if txt.contains("Ferrox Rust built-in shim") {
                let _ = fs::remove_file(&bin_file);
            }
        }
    }

    let mut report = vec![format!("Bootstrap $PREFIX ({arch}) estruturado em {}", prefix.display())];

    let cert_path = prefix.join("etc/tls/cert.pem");
    if force || !cert_path.exists() {
        match ureq::get("https://curl.se/ca/cacert.pem")
            .timeout(Duration::from_secs(25))
            .set("User-Agent", "Ferrox-Bootstrap/0.1.0")
            .call()
        {
            Ok(resp) => {
                let mut pem = Vec::new();
                if resp.into_reader().take(4 * 1024 * 1024).read_to_end(&mut pem).is_ok() && !pem.is_empty() {
                    if fs::write(&cert_path, &pem).is_ok() {
                        report.push(format!("CA Bundle TLS instalado ({} KB) em $PREFIX/etc/tls/cert.pem", pem.len() / 1024));
                    }
                }
            }
            Err(_) => {
                report.push("Aviso: nao foi possivel baixar cacert.pem agora (TLS nativo rustls continua ativo).".to_string());
            }
        }
    } else {
        report.push("CA Bundle TLS ja presente em $PREFIX/etc/tls/cert.pem".to_string());
    }

    match termux_pkg_update(prefix) {
        Ok(msg) => {
            report.push(msg);
            if !prefix.join("share/terminfo/x/xterm-256color").exists() {
                let (n_ok, n_msg) = run_pkg_command(prefix, &["install".to_string(), "ncurses".to_string()]);
                if n_ok { report.push(n_msg); } else { report.push(format!("Aviso ncurses: {n_msg}")); }
            }
            if !prefix.join("bin/zsh").exists() {
                let (z_ok, z_msg) = run_pkg_command(prefix, &["install".to_string(), "zsh".to_string()]);
                if z_ok { report.push(z_msg); } else { report.push(format!("Aviso zsh: {z_msg}")); }
            }
        }
        Err(e) => report.push(format!("Aviso pkg update: {e}")),
    }

    (true, report.join("\n"))
}

fn run_curl_command(root: &Path, cwd_rel: &str, args: &[String]) -> (bool, String) {
    if args.is_empty() || args.iter().any(|a| a == "--help" || a == "-h") {
        return (true, "Uso: curl [-s] [-L] [-I] [-X METHOD] [-H 'K: V'] [-d BODY] [-o OUT] <URL>".to_string());
    }
    let mut method = "GET".to_string();
    let mut headers: Vec<(String, String)> = Vec::new();
    let mut body: Option<String> = None;
    let mut out_file: Option<String> = None;
    let mut head_only = false;
    let mut url: Option<String> = None;

    let mut i = 0;
    while i < args.len() {
        let a = args[i].as_str();
        match a {
            "-I" | "--head" => {
                head_only = true;
                method = "HEAD".to_string();
                i += 1;
            }
            "-X" | "--request" if i + 1 < args.len() => {
                method = args[i + 1].to_uppercase();
                i += 2;
            }
            "-H" | "--header" if i + 1 < args.len() => {
                if let Some((k, v)) = args[i + 1].split_once(':') {
                    headers.push((k.trim().to_string(), v.trim().to_string()));
                }
                i += 2;
            }
            "-d" | "--data" | "--data-raw" if i + 1 < args.len() => {
                if method == "GET" {
                    method = "POST".to_string();
                }
                body = Some(args[i + 1].clone());
                i += 2;
            }
            "-o" | "--output" if i + 1 < args.len() => {
                out_file = Some(args[i + 1].clone());
                i += 2;
            }
            "-s" | "--silent" | "-S" | "-L" | "--location" | "-f" | "--fail" => {
                i += 1;
            }
            _ if a.starts_with('-') => {
                i += 1;
            }
            _ => {
                url = Some(args[i].clone());
                i += 1;
            }
        }
    }

    let Some(target_url) = url else {
        return (false, "curl: informe uma URL HTTPS/HTTP.".to_string());
    };
    let mut req = ureq::request(&method, &target_url)
        .timeout(Duration::from_secs(35))
        .set("User-Agent", "Ferrox-curl/0.1.0");
    for (k, v) in &headers {
        req = req.set(k, v);
    }
    let resp_res = if let Some(b) = body {
        req.send_string(&b)
    } else {
        req.call()
    };

    let resp = match resp_res {
        Ok(r) => r,
        Err(ureq::Error::Status(code, r)) => {
            let txt = r.into_string().unwrap_or_default();
            return (false, format!("curl HTTP {code}: {}", txt.chars().take(400).collect::<String>()));
        }
        Err(e) => return (false, format!("curl erro de conexao: {e}")),
    };

    if head_only {
        let mut lines = vec![format!("HTTP {} {}", resp.status(), resp.status_text())];
        for name in resp.headers_names() {
            if let Some(val) = resp.header(&name) {
                lines.push(format!("{name}: {val}"));
            }
        }
        return (true, lines.join("\n"));
    }

    let mut bytes = Vec::new();
    if let Err(e) = resp.into_reader().take(MAX_ARCHIVE_BYTES + 1).read_to_end(&mut bytes) {
        return (false, format!("curl erro lendo resposta: {e}"));
    }
    if bytes.len() as u64 > MAX_ARCHIVE_BYTES {
        return (false, "curl: resposta excede limite de 48 MB.".to_string());
    }

    if let Some(dest) = out_file {
        match resolve_confined(root, cwd_rel, &dest, false) {
            Ok((dst, _)) => {
                if let Some(parent) = dst.parent() {
                    let _ = fs::create_dir_all(parent);
                }
                match fs::write(&dst, &bytes) {
                    Ok(_) => (true, format!("Salvo em {dest} ({} bytes).", bytes.len())),
                    Err(e) => (false, e.to_string()),
                }
            }
            Err(e) => (false, e),
        }
    } else {
        let mut txt = String::from_utf8_lossy(&bytes).to_string();
        if txt.len() > 32 * 1024 {
            txt.truncate(32 * 1024);
            txt.push_str("\n... (saida truncada)");
        }
        (true, txt)
    }
}

fn run_wget_command(root: &Path, cwd_rel: &str, args: &[String]) -> (bool, String) {
    let mut out_file: Option<String> = None;
    let mut url: Option<String> = None;
    let mut i = 0;
    while i < args.len() {
        let a = args[i].as_str();
        if (a == "-O" || a == "--output-document") && i + 1 < args.len() {
            out_file = Some(args[i + 1].clone());
            i += 2;
        } else if a.starts_with('-') {
            i += 1;
        } else {
            url = Some(args[i].clone());
            i += 1;
        }
    }
    let Some(target_url) = url else {
        return (false, "Uso: wget [-q] [-O arquivo] <URL>".to_string());
    };
    let dest_name = out_file.unwrap_or_else(|| {
        target_url
            .split('?')
            .next()
            .unwrap_or(&target_url)
            .rsplit('/')
            .next()
            .filter(|s| !s.is_empty())
            .unwrap_or("index.html")
            .to_string()
    });
    run_curl_command(root, cwd_rel, &["-o".to_string(), dest_name, target_url])
}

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
        "git" => run_git_command(root, cwd_rel, &args, user_env),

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
        "diff" => {
            let clean_args: Vec<&str> = args
                .iter()
                .map(|s| s.as_str())
                .filter(|s| !s.starts_with('-'))
                .collect();
            if clean_args.len() < 2 {
                return (false, "Uso: diff <arquivo_a> <arquivo_b>".to_string(), cwd_rel.to_string());
            }
            let (a_rel, b_rel) = (clean_args[0], clean_args[1]);
            let a_res = resolve_confined(root, cwd_rel, a_rel, true).and_then(|(p, _)| fs::read_to_string(p).map_err(|e| e.to_string()));
            let b_res = resolve_confined(root, cwd_rel, b_rel, true).and_then(|(p, _)| fs::read_to_string(p).map_err(|e| e.to_string()));
            match (a_res, b_res) {
                (Ok(a_txt), Ok(b_txt)) => {
                    let out = build_unified_diff(&a_txt, &b_txt, &format!("{a_rel} -> {b_rel}"));
                    (true, out, cwd_rel.to_string())
                }
                (Err(e), _) => (false, format!("diff: {a_rel}: {e}"), cwd_rel.to_string()),
                (_, Err(e)) => (false, format!("diff: {b_rel}: {e}"), cwd_rel.to_string()),
            }
        }
        _ => {
            // Execute real Android shell (/system/bin/sh) inside workspace with $PREFIX
            let work_dir = resolve_confined(root, cwd_rel, "", true)
                .map(|(p, _)| p)
                .unwrap_or_else(|_| root.to_path_buf());
            let raw_cmd = clean_tokens.join(" ");
            let lower_cmd = raw_cmd.to_lowercase();
            if lower_cmd.contains("rm -rf /") || lower_cmd == "rm -rf ." || lower_cmd == "rm -rf *" || lower_cmd == "rm -rf ~" {
                return (false, "Comando bloqueado por seguranca para evitar apagamento total.".to_string(), cwd_rel.to_string());
            }
            let zsh_bin = prefix.join("bin/zsh");
            let bash_bin = prefix.join("bin/bash");
            let shell_path: PathBuf = if zsh_bin.exists() { zsh_bin } else if bash_bin.exists() { bash_bin } else { PathBuf::from("/system/bin/sh") };
            let mut command = Command::new(&shell_path);
            command
                .arg("-c")
                .arg(&raw_cmd)
                .current_dir(&work_dir)
                .env("HOME", root)
                .env("ZDOTDIR", root)
                .env("PREFIX", prefix)
                .env("TMPDIR", prefix.join("tmp"))
                .env("LD_LIBRARY_PATH", format!("{}/lib", prefix.to_string_lossy()))
                .env("PATH", format!("{}/bin:/system/bin:/system/xbin", prefix.to_string_lossy()));
            let blocked_internal = [
                "GEMINI_API_KEY", "OPENAI_API_KEY", "ANTHROPIC_API_KEY", "OPENROUTER_API_KEY",
                "GROQ_API_KEY", "CUSTOM_AI_API_KEY", "CUSTOM_AI_BASE_URL",
                "OAUTH_GITHUB_ACCESS_TOKEN", "GOOGLE_WEB_CLIENT_ID", "GITHUB_OAUTH_CLIENT_ID",
            ];
            for (k, v) in user_env {
                if !blocked_internal.contains(&k.as_str()) {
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

struct AiCallErr {
    message: String,
    fallback_needed: bool,
}

impl AiCallErr {
    fn fatal(msg: impl Into<String>) -> Self {
        Self { message: msg.into(), fallback_needed: false }
    }
    fn cascade(msg: impl Into<String>) -> Self {
        Self { message: msg.into(), fallback_needed: true }
    }
}

fn is_retryable_status(code: u16) -> bool {
    matches!(code, 404 | 408 | 429 | 500 | 502 | 503 | 504)
}

fn extract_api_error_message(raw_body: &str) -> Option<String> {
    if let Ok(v) = serde_json::from_str::<Value>(raw_body) {
        let msg = v
            .get("error")
            .and_then(|e| e.get("message").or_else(|| if e.is_string() { Some(e) } else { None }))
            .or_else(|| v.get("message"))
            .and_then(|m| m.as_str())
            .map(|s| s.trim().to_string())
            .filter(|s| !s.is_empty());
        if let Some(m) = msg {
            let short = if m.chars().count() > 180 {
                format!("{}...", m.chars().take(180).collect::<String>())
            } else {
                m
            };
            return Some(short);
        }
    }
    let trimmed = raw_body.trim();
    if !trimmed.is_empty() && !trimmed.starts_with('<') {
        let short = if trimmed.chars().count() > 160 {
            format!("{}...", trimmed.chars().take(160).collect::<String>())
        } else {
            trimmed.to_string()
        };
        return Some(short);
    }
    None
}

fn extract_text_from_parts(val: &Value, parts: &mut Vec<String>) {
    match val {
        Value::String(s) => {
            if !s.is_empty() {
                parts.push(s.clone());
            }
        }
        Value::Array(arr) => {
            for item in arr {
                extract_text_from_parts(item, parts);
            }
        }
        Value::Object(map) => {
            let kind = map.get("type").and_then(|v| v.as_str()).unwrap_or("");
            if matches!(kind, "thought" | "thought_signature" | "reasoning" | "function_call" | "function_result" | "tool_use" | "tool_result") {
                return;
            }
            if let Some(t) = map.get("text").and_then(|v| v.as_str()) {
                if !t.is_empty() {
                    parts.push(t.to_string());
                    return;
                }
            }
            if let Some(c) = map.get("content") {
                extract_text_from_parts(c, parts);
            }
            if let Some(p) = map.get("parts") {
                extract_text_from_parts(p, parts);
            }
        }
        _ => {}
    }
}

fn extract_interaction_text(v: &Value) -> String {
    if let Some(ot) = v.get("output_text").and_then(|x| x.as_str()) {
        if !ot.trim().is_empty() {
            return ot.trim().to_string();
        }
    }
    let mut parts: Vec<String> = Vec::new();
    if let Some(steps) = v.get("steps").and_then(|x| x.as_array()) {
        for step in steps {
            let kind = step.get("type").and_then(|x| x.as_str()).unwrap_or("");
            if matches!(kind, "user_input" | "function_result" | "thought" | "thought_signature" | "reasoning" | "function_call") {
                continue;
            }
            if let Some(content) = step.get("content") {
                extract_text_from_parts(content, &mut parts);
            } else if let Some(text) = step.get("text").and_then(|x| x.as_str()) {
                if !text.is_empty() {
                    parts.push(text.to_string());
                }
            } else if let Some(p) = step.get("parts") {
                extract_text_from_parts(p, &mut parts);
            }
        }
    }
    if parts.is_empty() {
        if let Some(outputs) = v.get("outputs").and_then(|x| x.as_array()) {
            for item in outputs {
                extract_text_from_parts(item, &mut parts);
            }
        }
    }
    if parts.is_empty() {
        if let Some(output) = v.get("output") {
            extract_text_from_parts(output, &mut parts);
        }
    }
    if parts.is_empty() {
        if let Some(candidates) = v.get("candidates").and_then(|x| x.as_array()) {
            if let Some(first) = candidates.first() {
                if let Some(content) = first.get("content") {
                    extract_text_from_parts(content, &mut parts);
                }
            }
        }
    }
    parts.join("\n").trim().to_string()
}

fn collect_function_calls(v: &Value) -> (Vec<Value>, Vec<Value>) {
    let mut calls: Vec<Value> = Vec::new();
    let mut model_steps: Vec<Value> = Vec::new();

    fn scan_array(arr: &[Value], calls: &mut Vec<Value>, model_steps: &mut Vec<Value>) {
        for item in arr {
            let kind = item.get("type").and_then(|t| t.as_str()).unwrap_or("");
            if kind == "function_call" {
                calls.push(item.clone());
                model_steps.push(item.clone());
            } else if kind == "model_output" {
                let mut found_inner = false;
                if let Some(content_arr) = item.get("content").and_then(|c| c.as_array()) {
                    for sub in content_arr {
                        if sub.get("type").and_then(|t| t.as_str()).unwrap_or("") == "function_call" {
                            calls.push(sub.clone());
                            found_inner = true;
                        }
                    }
                }
                if found_inner || item.get("content").is_some() {
                    model_steps.push(item.clone());
                }
            } else if !kind.is_empty() && kind != "text" {
                if let Some(fc) = item.get("function_call") {
                    calls.push(fc.clone());
                }
                model_steps.push(item.clone());
            }
        }
    }

    if let Some(steps) = v.get("steps").and_then(|s| s.as_array()) {
        scan_array(steps, &mut calls, &mut model_steps);
    }
    if calls.is_empty() {
        if let Some(outputs) = v.get("outputs").and_then(|o| o.as_array()) {
            scan_array(outputs, &mut calls, &mut model_steps);
        }
    }
    (calls, model_steps)
}

fn snippet_for_empty_reply(v: &Value) -> String {
    let raw = serde_json::to_string(v).unwrap_or_default();
    if raw.chars().count() > 240 {
        format!("{}...", raw.chars().take(240).collect::<String>())
    } else {
        raw
    }
}

fn empty_reply_error(provider: &str, model: &str, v: &Value, tool_actions: &[String]) -> AiCallErr {
    let status = v.get("status").and_then(|s| s.as_str()).unwrap_or("sem status");
    let finish = v
        .get("choices")
        .and_then(|c| c.as_array())
        .and_then(|a| a.first())
        .and_then(|c| c.get("finish_reason"))
        .and_then(|f| f.as_str())
        .or_else(|| v.get("stop_reason").and_then(|s| s.as_str()))
        .unwrap_or("");
    let tools_info = if tool_actions.is_empty() {
        "nenhuma".to_string()
    } else {
        tool_actions.join(", ")
    };
    let finish_part = if finish.is_empty() {
        String::new()
    } else {
        format!(" · stop={finish}")
    };
    let snippet = snippet_for_empty_reply(v);
    AiCallErr::cascade(format!(
        "{provider} ({model}) retornou resposta vazia (status={status}{finish_part} · ferramentas={tools_info}). Resposta bruta: {snippet}"
    ))
}

fn humanize_status_error(code: u16, raw_body: &str) -> String {
    let lower = raw_body.to_lowercase();
    if code == 401
        || code == 403
        || lower.contains("api_key_invalid")
        || lower.contains("api key not valid")
        || lower.contains("permission_denied")
    {
        return "Chave da API invalida ou sem permissao. Abra a engrenagem (Configuracoes -> Provedores de IA).".to_string();
    }
    if lower.contains("token")
        && (lower.contains("exceed")
            || lower.contains("limit")
            || lower.contains("too long")
            || lower.contains("maximum context"))
    {
        return "O contexto excedeu o limite de tokens. Inicie uma nova conversa (+ Novo App).".to_string();
    }
    if code == 429 || lower.contains("resource_exhausted") || lower.contains("quota") || lower.contains("rate limit") {
        return "Cota ou limite da API atingido (429).".to_string();
    }
    if code == 404 || lower.contains("not_found") {
        return "Modelo selecionado nao disponivel na API (404).".to_string();
    }
    if code == 400 {
        if lower.contains("paid") || lower.contains("billing") {
            return "Este modelo exige faturamento ativo na conta.".to_string();
        }
        if let Some(detail) = extract_api_error_message(raw_body) {
            return format!("Requisicao recusada pela API (400): {detail}");
        }
        return "Requisicao recusada pela API (400).".to_string();
    }
    if code == 408 || code == 504 {
        return "Tempo limite esgotado esperando resposta da API.".to_string();
    }
    if matches!(code, 500 | 502 | 503) {
        return format!("Servidor da IA instavel ({code}).");
    }
    format!("A API retornou erro ({code}).")
}

fn humanize_network_error(err: &ureq::Error) -> String {
    let msg = err.to_string().to_lowercase();
    if msg.contains("dns") || msg.contains("resolve") || msg.contains("failed to lookup") {
        return "Sem conexao com a internet ou falha de DNS.".to_string();
    }
    if msg.contains("timed out") || msg.contains("timeout") {
        return "Tempo de conexao esgotado.".to_string();
    }
    if msg.contains("tls") || msg.contains("ssl") || msg.contains("certificate") {
        return "Falha TLS ao conectar na API. Verifique a data/hora do aparelho.".to_string();
    }
    "Nao foi possivel conectar a API da IA.".to_string()
}

// =========================================================================
// Capa 2 & 3: MCP Client Universal (stdio + SSE/HTTP) + Cache de Capacidades
// =========================================================================

#[derive(Debug, Clone, Deserialize, Serialize)]
struct McpServerDef {
    #[serde(default)]
    id: String,
    #[serde(default)]
    name: String,
    #[serde(default = "default_mcp_transport")]
    transport: String,
    #[serde(default)]
    command: String,
    #[serde(default)]
    url: String,
    #[serde(default = "default_true")]
    enabled: bool,
}

fn default_mcp_transport() -> String { "stdio".to_string() }
fn default_true() -> bool { true }

#[derive(Debug, Clone, Serialize, Deserialize)]
struct McpToolDescriptor {
    server_id: String,
    server_name: String,
    name: String,
    description: String,
    input_schema: Value,
}

fn load_mcp_servers(prefix: &Path) -> Vec<McpServerDef> {
    let p = prefix.join("etc/ferrox_mcp.json");
    if let Ok(raw) = fs::read_to_string(p) {
        if let Ok(list) = serde_json::from_str::<Vec<McpServerDef>>(&raw) {
            return list;
        }
    }
    Vec::new()
}

fn load_model_native_tools_flag(prefix: &Path, provider: &str, model: &str) -> bool {
    let p = prefix.join("tmp/ferrox_model_caps.json");
    if let Ok(raw) = fs::read_to_string(p) {
        if let Ok(v) = serde_json::from_str::<Value>(&raw) {
            let key = format!("{provider}:{model}");
            if let Some(flag) = v.get(&key).and_then(|x| x.as_bool()) {
                return flag;
            }
        }
    }
    true
}

fn save_model_native_tools_flag(prefix: &Path, provider: &str, model: &str, supported: bool) {
    let p = prefix.join("tmp/ferrox_model_caps.json");
    if let Some(parent) = p.parent() {
        let _ = fs::create_dir_all(parent);
    }
    let mut map: BTreeMap<String, bool> = fs::read_to_string(&p)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default();
    map.insert(format!("{provider}:{model}"), supported);
    if let Ok(txt) = serde_json::to_string_pretty(&map) {
        let _ = fs::write(p, txt);
    }
}

fn is_tools_400_error(code: u16, raw_body: &str) -> bool {
    if code != 400 && code != 422 {
        return false;
    }
    let l = raw_body.to_lowercase();
    l.contains("tool")
        || l.contains("function")
        || l.contains("schema")
        || l.contains("unsupported")
        || l.contains("not support")
        || l.contains("tool_choice")
}

fn extract_jsonrpc_from_sse(raw: &str, expected_id: u64) -> Option<Value> {
    if let Ok(v) = serde_json::from_str::<Value>(raw) {
        if v.get("id").and_then(|x| x.as_u64()) == Some(expected_id) || v.get("result").is_some() || v.get("error").is_some() {
            return Some(v);
        }
    }
    for line in raw.lines() {
        let trimmed = line.trim();
        if let Some(data) = trimmed.strip_prefix("data:") {
            let clean = data.trim();
            if let Ok(v) = serde_json::from_str::<Value>(clean) {
                if v.get("id").and_then(|x| x.as_u64()) == Some(expected_id) || v.get("result").is_some() {
                    return Some(v);
                }
            }
        }
    }
    None
}

fn mcp_stdio_exchange(prefix: &Path, command_str: &str, method: &str, params: Value) -> Result<Value, String> {
    if command_str.trim().is_empty() {
        return Err("Comando stdio vazio.".to_string());
    }
    let zsh_bin = prefix.join("bin/zsh");
    let bash_bin = prefix.join("bin/bash");
    let shell_path: PathBuf = if zsh_bin.exists() { zsh_bin } else if bash_bin.exists() { bash_bin } else { PathBuf::from("/system/bin/sh") };
    let mut child = Command::new(&shell_path)
        .arg("-c")
        .arg(command_str)
        .stdin(Stdio::piped())
        .stdout(Stdio::piped())
        .stderr(Stdio::null())
        .env("PREFIX", prefix)
        .env("TMPDIR", prefix.join("tmp"))
        .env("LD_LIBRARY_PATH", format!("{}/lib", prefix.to_string_lossy()))
        .env("PATH", format!("{}/bin:/system/bin:/system/xbin", prefix.to_string_lossy()))
        .spawn()
        .map_err(|e| format!("Falha ao iniciar MCP stdio: {e}"))?;

    let mut stdin = child.stdin.take().ok_or_else(|| "Stdin indisponivel".to_string())?;
    let stdout = child.stdout.take().ok_or_else(|| "Stdout indisponivel".to_string())?;

    let init_req = json!({
        "jsonrpc": "2.0",
        "id": 1,
        "method": "initialize",
        "params": {
            "protocolVersion": "2024-11-05",
            "capabilities": {},
            "clientInfo": { "name": "Ferrox", "version": "0.1.0" }
        }
    });
    let notif = json!({ "jsonrpc": "2.0", "method": "notifications/initialized" });
    let call_req = json!({ "jsonrpc": "2.0", "id": 2, "method": method, "params": params });

    let _ = writeln!(stdin, "{}", init_req);
    let _ = writeln!(stdin, "{}", notif);
    let _ = writeln!(stdin, "{}", call_req);
    let _ = stdin.flush();
    drop(stdin);

    let (tx, rx) = mpsc::channel::<Result<Value, String>>();
    std::thread::spawn(move || {
        let reader = BufReader::new(stdout);
        for line in reader.lines().map_while(Result::ok) {
            let trimmed = line.trim();
            if trimmed.is_empty() { continue; }
            if let Ok(v) = serde_json::from_str::<Value>(trimmed) {
                if v.get("id").and_then(|x| x.as_u64()) == Some(2) {
                    let _ = tx.send(Ok(v));
                    return;
                }
            }
        }
        let _ = tx.send(Err("Servidor MCP stdio encerrou sem responder.".to_string()));
    });

    let res = match rx.recv_timeout(Duration::from_secs(7)) {
        Ok(r) => r,
        Err(_) => Err("Timeout aguardando resposta MCP stdio (7s).".to_string()),
    };
    let _ = child.kill();
    let _ = child.wait();
    let resp = res?;
    if let Some(err) = resp.get("error") {
        return Err(format!("Erro MCP: {}", err));
    }
    Ok(resp.get("result").cloned().unwrap_or_else(|| json!({})))
}

fn mcp_http_sse_exchange(url: &str, method: &str, params: Value) -> Result<Value, String> {
    if url.trim().is_empty() {
        return Err("URL MCP SSE/HTTP vazia.".to_string());
    }
    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(8))
        .timeout_read(Duration::from_secs(12))
        .build();
    let req_body = json!({
        "jsonrpc": "2.0",
        "id": 2,
        "method": method,
        "params": params
    });
    let resp = agent
        .post(url.trim())
        .set("Content-Type", "application/json")
        .set("Accept", "application/json, text/event-stream")
        .send_json(req_body)
        .map_err(|e| format!("Falha MCP SSE/HTTP: {e}"))?;
    let mut raw = String::new();
    resp.into_reader()
        .take(512 * 1024)
        .read_to_string(&mut raw)
        .map_err(|e| format!("Erro lendo resposta MCP: {e}"))?;
    let parsed = extract_jsonrpc_from_sse(&raw, 2)
        .ok_or_else(|| "Resposta MCP SSE/HTTP fora do formato JSON-RPC 2.0.".to_string())?;
    if let Some(err) = parsed.get("error") {
        return Err(format!("Erro MCP: {err}"));
    }
    Ok(parsed.get("result").cloned().unwrap_or_else(|| json!({})))
}

fn mcp_list_server_tools(prefix: &Path, srv: &McpServerDef) -> Result<Vec<McpToolDescriptor>, String> {
    let result = if srv.transport == "stdio" {
        mcp_stdio_exchange(prefix, &srv.command, "tools/list", json!({}))?
    } else {
        mcp_http_sse_exchange(&srv.url, "tools/list", json!({}))?
    };
    let tools = result.get("tools").and_then(|x| x.as_array()).cloned().unwrap_or_default();
    let mut out = Vec::new();
    for t in tools {
        let name = t.get("name").and_then(|x| x.as_str()).unwrap_or("").to_string();
        if name.is_empty() { continue; }
        let desc = t.get("description").and_then(|x| x.as_str()).unwrap_or("").to_string();
        let schema = t.get("inputSchema").cloned().unwrap_or_else(|| json!({ "type": "object", "properties": {} }));
        out.push(McpToolDescriptor {
            server_id: srv.id.clone(),
            server_name: srv.name.clone(),
            name,
            description: desc,
            input_schema: schema,
        });
    }
    Ok(out)
}

fn mcp_discover_all(prefix: &Path) -> Vec<McpToolDescriptor> {
    let servers = load_mcp_servers(prefix);
    let mut all = Vec::new();
    for srv in servers.into_iter().filter(|s| s.enabled) {
        if let Ok(tools) = mcp_list_server_tools(prefix, &srv) {
            all.extend(tools);
        }
    }
    let cache_p = prefix.join("tmp/ferrox_mcp_cache.json");
    if let Ok(txt) = serde_json::to_string(&all) {
        let _ = fs::write(cache_p, txt);
    }
    all
}

fn mcp_load_cached_or_discover(prefix: &Path) -> Vec<McpToolDescriptor> {
    let cache_p = prefix.join("tmp/ferrox_mcp_cache.json");
    if let Ok(txt) = fs::read_to_string(&cache_p) {
        if let Ok(list) = serde_json::from_str::<Vec<McpToolDescriptor>>(&txt) {
            if !list.is_empty() {
                return list;
            }
        }
    }
    mcp_discover_all(prefix)
}

fn mcp_call_tool(prefix: &Path, server_id: &str, tool_name: &str, arguments: &Value) -> Result<Value, String> {
    let servers = load_mcp_servers(prefix);
    let srv = servers
        .into_iter()
        .find(|s| s.enabled && (s.id == server_id || s.name.eq_ignore_ascii_case(server_id)))
        .ok_or_else(|| format!("Servidor MCP '{server_id}' nao encontrado ou desativado."))?;
    let params = json!({ "name": tool_name, "arguments": arguments });
    if srv.transport == "stdio" {
        mcp_stdio_exchange(prefix, &srv.command, "tools/call", params)
    } else {
        mcp_http_sse_exchange(&srv.url, "tools/call", params)
    }
}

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
            "description": "Executa comando no terminal (local: shell, git, tar, zip, unzip, gzip, gunzip, diff, sha256sum, grep, find, curl, wget; compiladores apenas quando Termux externo estiver conectado).",
            "parameters": {
                "type": "object",
                "properties": {
                    "command": { "type": "string", "description": "Comando shell a executar" },
                    "summary": { "type": "string", "description": "Resumo curto em portugues do que este comando faz." }
                },
                "required": ["command", "summary"]
            }
        },
        {
            "type": "function",
            "name": "buscar_ferramentas",
            "description": "Busca ferramentas locais e de servidores MCP conectados sob demanda por palavra-chave.",
            "parameters": {
                "type": "object",
                "properties": {
                    "query": { "type": "string", "description": "Objetivo ou nome da ferramenta (vazio lista todas)" }
                }
            }
        },
        {
            "type": "function",
            "name": "executar_mcp",
            "description": "Executa uma ferramenta de servidor MCP descoberta por `buscar_ferramentas`.",
            "parameters": {
                "type": "object",
                "properties": {
                    "server": { "type": "string", "description": "ID ou nome do servidor MCP" },
                    "tool": { "type": "string", "description": "Nome da ferramenta MCP" },
                    "arguments": { "type": "object", "description": "Argumentos JSON da ferramenta" }
                },
                "required": ["server", "tool"]
            }
        }
    ])
}

fn build_combined_tools(discovered_mcp: &[McpToolDescriptor]) -> Value {
    let mut arr = workspace_tools().as_array().cloned().unwrap_or_default();
    for t in discovered_mcp.iter().take(12) {
        let alias = format!("mcp__{}__{}", t.server_id, t.name);
        arr.push(json!({
            "type": "function",
            "name": alias,
            "description": format!("[MCP: {}] {}", t.server_name, t.description),
            "parameters": t.input_schema
        }));
    }
    Value::Array(arr)
}

fn is_known_tool(name: &str, discovered_mcp: &[McpToolDescriptor]) -> bool {
    matches!(
        name,
        "list_files" | "read_file" | "write_file" | "search_files" | "run_command" | "buscar_ferramentas" | "executar_mcp"
    ) || name.starts_with("mcp__") || discovered_mcp.iter().any(|t| t.name == name)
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

    fn confirm_command(&mut self, command: &str, summary: &str) -> Value {
        if self.obj.is_null() {
            return json!({ "approved": false, "user_feedback": "Bridge JNI indisponivel." });
        }
        let Ok(s1) = self.env.new_string(command) else {
            return json!({ "approved": false, "user_feedback": "Falha alocando comando." });
        };
        let Ok(s2) = self.env.new_string(summary) else {
            return json!({ "approved": false, "user_feedback": "Falha alocando resumo." });
        };
        let o1 = JObject::from(s1);
        let o2 = JObject::from(s2);
        let res = self.env.call_method(
            self.obj,
            "confirmCommand",
            "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;",
            &[JValue::Object(&o1), JValue::Object(&o2)],
        );
        if self.env.exception_check().unwrap_or(false) {
            let _ = self.env.exception_clear();
            let _ = self.env.delete_local_ref(o1);
            let _ = self.env.delete_local_ref(o2);
            return json!({ "approved": false, "user_feedback": "Excecao JNI na confirmacao." });
        }
        let _ = self.env.delete_local_ref(o1);
        let _ = self.env.delete_local_ref(o2);
        match res.and_then(|v| v.l()) {
            Ok(ret_obj) if !ret_obj.is_null() => {
                let jstr = JString::from(ret_obj);
                let out: String = self.env.get_string(&jstr).map(|s| s.into()).unwrap_or_default();
                let _ = self.env.delete_local_ref(JObject::from(jstr));
                serde_json::from_str(&out).unwrap_or_else(|_| json!({ "approved": false }))
            }
            _ => json!({ "approved": false }),
        }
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
    discovered_mcp: &mut Vec<McpToolDescriptor>,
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
            let summary = args.get("summary").and_then(|v| v.as_str()).unwrap_or("Executar comando no terminal.");
            bridge.emit_progress("confirm", &format!("Aguardando confirmacao: {cmd}"));
            let decision = bridge.confirm_command(cmd, summary);
            let approved = decision.get("approved").and_then(|v| v.as_bool()).unwrap_or(false);
            if !approved {
                let feedback = decision.get("user_feedback").and_then(|v| v.as_str()).unwrap_or("Comando recusado pelo usuario.");
                trace_log.push(format!("Comando recusado: {cmd} -> {feedback}"));
                tool_actions.push(format!("run_command(recusado: {cmd})"));
                return json!({
                    "ok": false,
                    "approved": false,
                    "user_feedback": feedback,
                    "instruction": "O usuario recusou ou enviou alternativa. Siga o que o usuario pediu."
                }).to_string();
            }
            let short = if cmd.chars().count() > 48 { format!("{}...", cmd.chars().take(48).collect::<String>()) } else { cmd.to_string() };
            let msg = format!("Executando comando: {short}");
            bridge.emit_progress("tool", &msg);
            trace_log.push(msg);
            tool_actions.push(format!("run_command({cmd})"));
            if let Some(raw_tx) = bridge.call_saf_tool(
                "termux_exec",
                &json!({ "command": cmd, "mode": "visual" }).to_string(),
            ) {
                if let Ok(termux_try) = serde_json::from_str::<Value>(&raw_tx) {
                    if termux_try.get("handled").and_then(|v| v.as_bool()).unwrap_or(false) {
                        let ok = termux_try.get("ok").and_then(|v| v.as_bool()).unwrap_or(false);
                        let out = termux_try.get("output").and_then(|v| v.as_str()).unwrap_or("").to_string();
                        return json!({ "ok": ok, "output": out, "via": "termux" }).to_string();
                    }
                }
            }
            let (ok, out, _) = run_command_chain(&root.to_string_lossy(), &prefix.to_string_lossy(), "", cmd, env_json);
            json!({ "ok": ok, "output": out, "via": "local" }).to_string()
        }
        "buscar_ferramentas" => {
            let query = args.get("query").and_then(|v| v.as_str()).unwrap_or("").trim().to_lowercase();
            bridge.emit_progress("tool", "Buscando ferramentas locais e MCP...");
            tool_actions.push(format!("buscar_ferramentas({query})"));
            let mcp_all = mcp_discover_all(prefix);
            let mut results = Vec::new();
            let locals = workspace_tools().as_array().cloned().unwrap_or_default();
            for lt in locals {
                let n = lt.get("name").and_then(|x| x.as_str()).unwrap_or("");
                let d = lt.get("description").and_then(|x| x.as_str()).unwrap_or("");
                if query.is_empty() || n.to_lowercase().contains(&query) || d.to_lowercase().contains(&query) {
                    results.push(json!({ "source": "local", "name": n, "description": d, "parameters": lt["parameters"] }));
                }
            }
            for mt in &mcp_all {
                let hay = format!("{} {} {}", mt.server_name, mt.name, mt.description).to_lowercase();
                if query.is_empty() || query.split_whitespace().any(|tok| hay.contains(tok)) {
                    if !discovered_mcp.iter().any(|x| x.server_id == mt.server_id && x.name == mt.name) {
                        discovered_mcp.push(mt.clone());
                    }
                    results.push(json!({
                        "source": "mcp",
                        "server": mt.server_id,
                        "serverName": mt.server_name,
                        "tool": mt.name,
                        "alias": format!("mcp__{}__{}", mt.server_id, mt.name),
                        "description": mt.description,
                        "inputSchema": mt.input_schema
                    }));
                }
            }
            json!({ "matches": results, "mcpCount": mcp_all.len() }).to_string()
        }
        "executar_mcp" => {
            let srv = args.get("server").and_then(|v| v.as_str()).unwrap_or("");
            let tool = args.get("tool").and_then(|v| v.as_str()).unwrap_or("");
            let call_args = args.get("arguments").cloned().unwrap_or_else(|| json!({}));
            let msg = format!("MCP [{srv}] -> {tool}");
            bridge.emit_progress("tool", &msg);
            trace_log.push(msg);
            tool_actions.push(format!("mcp:{srv}.{tool}"));
            match mcp_call_tool(prefix, srv, tool, &call_args) {
                Ok(v) => json!({ "ok": true, "result": v }).to_string(),
                Err(e) => json!({ "ok": false, "error": e }).to_string(),
            }
        }
        _ => {
            if let Some(rest) = name.strip_prefix("mcp__") {
                if let Some((srv_id, tool_name)) = rest.split_once("__") {
                    let msg = format!("MCP [{srv_id}] -> {tool_name}");
                    bridge.emit_progress("tool", &msg);
                    trace_log.push(msg);
                    tool_actions.push(format!("mcp:{srv_id}.{tool_name}"));
                    return match mcp_call_tool(prefix, srv_id, tool_name, args) {
                        Ok(v) => json!({ "ok": true, "result": v }).to_string(),
                        Err(e) => json!({ "ok": false, "error": e }).to_string(),
                    };
                }
            }
            if let Some(found) = discovered_mcp.iter().find(|t| t.name == name).cloned() {
                let msg = format!("MCP [{}] -> {}", found.server_id, found.name);
                bridge.emit_progress("tool", &msg);
                trace_log.push(msg);
                tool_actions.push(format!("mcp:{}.{}", found.server_id, found.name));
                return match mcp_call_tool(prefix, &found.server_id, &found.name, args) {
                    Ok(v) => json!({ "ok": true, "result": v }).to_string(),
                    Err(e) => json!({ "ok": false, "error": e }).to_string(),
                };
            }
            json!({ "error": format!("Ferramenta desconhecida: {name}") }).to_string()
        }
    }
}

// =========================================================================
// Capa 3: Analisador de Tags <tool>...</tool> & Auto-Correcao (Modo Texto)
// =========================================================================

fn build_tag_mode_system(base_sys: &str, discovered_mcp: &[McpToolDescriptor]) -> String {
    let mut s = String::from(base_sys);
    s.push_str(
        "\n\nMODO FERRAMENTAS POR TAGS (ativo para este modelo):\n\
Quando precisar executar qualquer ferramenta local ou MCP, responda usando EXATAMENTE:\n\
<tool>{\"name\":\"nome_da_ferramenta\",\"arguments\":{...}}</tool>\n\
Ferramentas: list_files, read_file, write_file, search_files, run_command, buscar_ferramentas, executar_mcp."
    );
    if !discovered_mcp.is_empty() {
        s.push_str("\nFerramentas MCP em cache:");
        for t in discovered_mcp.iter().take(12) {
            s.push_str(&format!("\n- mcp__{}__{}: {}", t.server_id, t.name, t.description));
        }
    }
    s.push_str("\nAguarde <tool_result> antes de continuar. Na resposta final ao usuario, NAO use tags <tool>.");
    s
}

enum ParsedTags {
    None,
    Calls(Vec<(String, Value)>),
    Invalid(String),
}

fn parse_tool_tags(text: &str, discovered_mcp: &[McpToolDescriptor]) -> ParsedTags {
    let mut idx = 0usize;
    let mut calls = Vec::new();
    while let Some(start_rel) = text[idx..].find("<tool>") {
        let content_start = idx + start_rel + "<tool>".len();
        let Some(end_rel) = text[content_start..].find("</tool>") else {
            return ParsedTags::Invalid("Tag <tool> aberta sem fechamento </tool>.".to_string());
        };
        let mut inner = text[content_start..content_start + end_rel].trim().to_string();
        if inner.starts_with("```") {
            inner = inner
                .trim_start_matches("```json")
                .trim_start_matches("```")
                .trim_end_matches("```")
                .trim()
                .to_string();
        }
        let parsed: Value = match serde_json::from_str(&inner) {
            Ok(v) => v,
            Err(_) => return ParsedTags::Invalid("JSON invalido dentro de <tool>...</tool>.".to_string()),
        };
        let name = parsed.get("name").and_then(|x| x.as_str()).unwrap_or("").trim().to_string();
        if name.is_empty() || !is_known_tool(&name, discovered_mcp) {
            return ParsedTags::Invalid(format!("Ferramenta desconhecida ou ausente: '{name}'."));
        }
        let args = parsed.get("arguments").cloned().unwrap_or_else(|| json!({}));
        calls.push((name, args));
        idx = content_start + end_rel + "</tool>".len();
    }
    if calls.is_empty() {
        ParsedTags::None
    } else {
        ParsedTags::Calls(calls)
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
) -> Result<Value, AiCallErr> {
    if api_key.trim().is_empty() {
        return Err(AiCallErr::fatal("Chave GEMINI_API_KEY ausente."));
    }
    let saf_mode = workspace_dir.starts_with("saf://");
    let root = Path::new(workspace_dir);
    let prefix = Path::new(prefix_dir);
    if !saf_mode { let _ = fs::create_dir_all(root); }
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

    let agent = ureq::AgentBuilder::new().timeout_connect(Duration::from_secs(20)).timeout_read(Duration::from_secs(90)).build();
    let mut discovered_mcp = mcp_load_cached_or_discover(prefix);
    let mut use_text_tags = !load_model_native_tools_flag(prefix, "gemini", model);
    let mut syntax_failures = 0usize;
    let mut tool_actions = Vec::new();
    let mut trace_log = Vec::new();
    let mut preview_html: Option<String> = None;

    for round in 0..MAX_TOOL_ROUNDS {
        let think_msg = if round == 0 {
            format!("Pensando com {model}...")
        } else {
            format!("Continuando ({model} · etapa {})...", round + 1)
        };
        bridge.emit_progress("thinking", &think_msg);
        trace_log.push(think_msg);

        let sys_final = if use_text_tags {
            build_tag_mode_system(system_instruction, &discovered_mcp)
        } else {
            system_instruction.to_string()
        };
        let mut body = json!({
            "model": model,
            "input": input_steps,
            "store": false
        });
        if !use_text_tags {
            body["tools"] = build_combined_tools(&discovered_mcp);
        }
        if !sys_final.trim().is_empty() {
            body["system_instruction"] = json!(sys_final);
        }

        let resp = agent
            .post("https://generativelanguage.googleapis.com/v1beta/interactions")
            .set("x-goog-api-key", api_key)
            .set("Content-Type", "application/json")
            .send_json(body);

        let v: Value = match resp {
            Ok(r) => r.into_json().map_err(|_| AiCallErr::cascade("Resposta incompleta da API Gemini."))?,
            Err(ureq::Error::Status(code, r)) => {
                let raw = r.into_string().unwrap_or_default();
                if !use_text_tags && is_tools_400_error(code, &raw) {
                    save_model_native_tools_flag(prefix, "gemini", model, false);
                    use_text_tags = true;
                    trace_log.push(format!("{model}: erro {code} em ferramentas nativas -> alternado para tags <tool>"));
                    continue;
                }
                let msg = humanize_status_error(code, &raw);
                return Err(if is_retryable_status(code) { AiCallErr::cascade(msg) } else { AiCallErr::fatal(msg) });
            }
            Err(err) => return Err(AiCallErr::cascade(humanize_network_error(&err))),
        };

        if v.get("status").and_then(|s| s.as_str()).unwrap_or("") == "failed" {
            let reason = v.get("error").and_then(|e| e.get("message")).and_then(|m| m.as_str()).unwrap_or("Execucao interrompida.");
            return Err(AiCallErr::fatal(humanize_status_error(400, reason)));
        }

        let (function_calls, steps) = collect_function_calls(&v);
        let out_text = extract_interaction_text(&v);

        if use_text_tags {
            match parse_tool_tags(&out_text, &discovered_mcp) {
                ParsedTags::None => {
                    if out_text.is_empty() {
                        return Err(empty_reply_error("Gemini", model, &v, &tool_actions));
                    }
                    bridge.emit_progress("done", "Finalizando resposta...");
                    return Ok(json!({
                        "ok": true,
                        "output": out_text,
                        "toolActions": tool_actions,
                        "traceLog": trace_log,
                        "previewHtml": preview_html
                    }));
                }
                ParsedTags::Invalid(why) => {
                    syntax_failures += 1;
                    trace_log.push(format!("Auto-correcao de tag ({syntax_failures}/2): {why}"));
                    if syntax_failures > 2 {
                        return Err(AiCallErr::cascade("Modelo falhou 2x no formato <tool>. Acionando fallback."));
                    }
                    input_steps.push(json!({ "type": "model_output", "content": [{ "type": "text", "text": out_text }] }));
                    input_steps.push(json!({
                        "type": "user_input",
                        "content": [{ "type": "text", "text": format!("Formato invalido ({why}). Tente novamente usando JSON valido em <tool>{{\"name\":\"...\",\"arguments\":{{...}}}}</tool>.") }]
                    }));
                    continue;
                }
                ParsedTags::Calls(calls) => {
                    syntax_failures = 0;
                    input_steps.push(json!({ "type": "model_output", "content": [{ "type": "text", "text": out_text }] }));
                    let mut result_buf = String::new();
                    for (tname, targs) in calls {
                        let res = exec_ai_tool(root, prefix, saf_mode, bridge, &tname, &targs, env_json, &mut tool_actions, &mut trace_log, &mut preview_html, &mut discovered_mcp);
                        result_buf.push_str(&format!("<tool_result name=\"{tname}\">{res}</tool_result>\n"));
                    }
                    input_steps.push(json!({ "type": "user_input", "content": [{ "type": "text", "text": result_buf }] }));
                    continue;
                }
            }
        }

        if function_calls.is_empty() {
            if out_text.is_empty() {
                return Err(empty_reply_error("Gemini", model, &v, &tool_actions));
            }
            bridge.emit_progress("done", "Finalizando resposta...");
            return Ok(json!({
                "ok": true,
                "output": out_text,
                "toolActions": tool_actions,
                "traceLog": trace_log,
                "previewHtml": preview_html
            }));
        }

        syntax_failures = 0;
        input_steps.extend(steps);
        for call in function_calls {
            let call_id = call.get("id").or_else(|| call.get("call_id")).and_then(|x| x.as_str()).unwrap_or("");
            let name = call.get("name").and_then(|x| x.as_str()).unwrap_or("");
            let args = call.get("arguments").or_else(|| call.get("args")).cloned().unwrap_or_else(|| json!({}));
            let result = exec_ai_tool(root, prefix, saf_mode, bridge, name, &args, env_json, &mut tool_actions, &mut trace_log, &mut preview_html, &mut discovered_mcp);
            input_steps.push(json!({
                "type": "function_result",
                "call_id": call_id,
                "name": name,
                "result": result
            }));
        }
    }
    Err(AiCallErr::cascade("Muitas etapas seguidas neste modelo."))
}

fn openai_format_tools(discovered_mcp: &[McpToolDescriptor]) -> Value {
    let raw = build_combined_tools(discovered_mcp);
    let arr = raw.as_array().cloned().unwrap_or_default();
    Value::Array(arr.into_iter().map(|t| {
        json!({
            "type": "function",
            "function": {
                "name": t["name"],
                "description": t["description"],
                "parameters": t["parameters"]
            }
        })
    }).collect())
}

fn anthropic_format_tools(discovered_mcp: &[McpToolDescriptor]) -> Value {
    let raw = build_combined_tools(discovered_mcp);
    let arr = raw.as_array().cloned().unwrap_or_default();
    Value::Array(arr.into_iter().map(|t| {
        json!({
            "name": t["name"],
            "description": t["description"],
            "input_schema": t["parameters"]
        })
    }).collect())
}

fn call_openai_compat_with_tools(
    provider: &str,
    base_url: &str,
    api_key: &str,
    model: &str,
    system_instruction: &str,
    history_json: &str,
    workspace_dir: &str,
    prefix_dir: &str,
    env_json: &str,
    bridge: &mut JniBridge,
) -> Result<Value, AiCallErr> {
    if provider != "custom" && api_key.trim().is_empty() {
        return Err(AiCallErr::fatal(format!("Chave de API ausente para '{provider}'.")));
    }
    let saf_mode = workspace_dir.starts_with("saf://");
    let root = Path::new(workspace_dir);
    let prefix = Path::new(prefix_dir);
    if !saf_mode { let _ = fs::create_dir_all(root); }
    let _ = fs::create_dir_all(prefix);

    let mut base_messages: Vec<Value> = Vec::new();
    let parsed: Value = serde_json::from_str(history_json).unwrap_or_else(|_| json!([]));
    if let Some(arr) = parsed.as_array() {
        for m in arr {
            let role = m.get("role").and_then(|v| v.as_str()).unwrap_or("user");
            let text = m.get("text").and_then(|v| v.as_str()).unwrap_or("");
            let mapped_role = if role == "model" || role == "assistant" { "assistant" } else { "user" };
            base_messages.push(json!({ "role": mapped_role, "content": text }));
        }
    }

    let endpoint = format!("{}/chat/completions", base_url.trim_end_matches('/'));
    let agent = ureq::AgentBuilder::new().timeout_connect(Duration::from_secs(20)).timeout_read(Duration::from_secs(90)).build();
    let mut discovered_mcp = mcp_load_cached_or_discover(prefix);
    let mut use_text_tags = !load_model_native_tools_flag(prefix, provider, model);
    let mut messages = base_messages.clone();
    let mut syntax_failures = 0usize;
    let mut tool_actions = Vec::new();
    let mut trace_log = Vec::new();
    let mut preview_html: Option<String> = None;

    for round in 0..MAX_TOOL_ROUNDS {
        let think_msg = if round == 0 {
            format!("Pensando com {model} ({provider})...")
        } else {
            format!("Continuando ({model} · etapa {})...", round + 1)
        };
        bridge.emit_progress("thinking", &think_msg);
        trace_log.push(think_msg);

        let sys_final = if use_text_tags {
            build_tag_mode_system(system_instruction, &discovered_mcp)
        } else {
            system_instruction.to_string()
        };
        let mut req_msgs = Vec::new();
        if !sys_final.trim().is_empty() {
            req_msgs.push(json!({ "role": "system", "content": sys_final }));
        }
        req_msgs.extend(messages.clone());

        let mut body = json!({ "model": model, "messages": req_msgs });
        if !use_text_tags {
            body["tools"] = openai_format_tools(&discovered_mcp);
            body["tool_choice"] = json!("auto");
        }
        let mut req = agent.post(&endpoint).set("Content-Type", "application/json");
        if !api_key.trim().is_empty() {
            req = req.set("Authorization", &format!("Bearer {}", api_key.trim()));
        }
        if provider == "openrouter" {
            req = req.set("HTTP-Referer", "https://github.com/inrryoff/GemAi-Studio").set("X-Title", "Ferrox IDE");
        }

        let v: Value = match req.send_json(body) {
            Ok(r) => r.into_json().map_err(|_| AiCallErr::cascade("Resposta incompleta da API."))?,
            Err(ureq::Error::Status(code, r)) => {
                let raw = r.into_string().unwrap_or_default();
                if !use_text_tags && is_tools_400_error(code, &raw) {
                    save_model_native_tools_flag(prefix, provider, model, false);
                    use_text_tags = true;
                    trace_log.push(format!("{model}: erro {code} em tools -> alternado para tags <tool>"));
                    continue;
                }
                let msg = humanize_status_error(code, &raw);
                return Err(if is_retryable_status(code) { AiCallErr::cascade(msg) } else { AiCallErr::fatal(msg) });
            }
            Err(err) => return Err(AiCallErr::cascade(humanize_network_error(&err))),
        };

        let msg = v.get("choices").and_then(|c| c.as_array()).and_then(|a| a.first()).and_then(|c| c.get("message")).cloned().unwrap_or_else(|| json!({}));
        let text_content = msg.get("content").and_then(|x| x.as_str()).unwrap_or("").to_string();

        if use_text_tags {
            match parse_tool_tags(&text_content, &discovered_mcp) {
                ParsedTags::None => {
                    bridge.emit_progress("done", "Finalizando resposta...");
                    if text_content.trim().is_empty() {
                        return Err(empty_reply_error(provider, model, &v, &tool_actions));
                    }
                    return Ok(json!({
                        "ok": true,
                        "output": text_content,
                        "toolActions": tool_actions,
                        "traceLog": trace_log,
                        "previewHtml": preview_html
                    }));
                }
                ParsedTags::Invalid(why) => {
                    syntax_failures += 1;
                    trace_log.push(format!("Auto-correcao de tag ({syntax_failures}/2): {why}"));
                    if syntax_failures > 2 {
                        return Err(AiCallErr::cascade("Modelo falhou 2x no formato <tool>. Acionando fallback."));
                    }
                    messages.push(json!({ "role": "assistant", "content": text_content }));
                    messages.push(json!({
                        "role": "user",
                        "content": format!("Formato invalido ({why}). Tente novamente usando JSON valido em <tool>{{\"name\":\"...\",\"arguments\":{{...}}}}</tool>.")
                    }));
                    continue;
                }
                ParsedTags::Calls(calls) => {
                    syntax_failures = 0;
                    messages.push(json!({ "role": "assistant", "content": text_content }));
                    let mut result_buf = String::new();
                    for (tname, targs) in calls {
                        let res = exec_ai_tool(root, prefix, saf_mode, bridge, &tname, &targs, env_json, &mut tool_actions, &mut trace_log, &mut preview_html, &mut discovered_mcp);
                        result_buf.push_str(&format!("<tool_result name=\"{tname}\">{res}</tool_result>\n"));
                    }
                    messages.push(json!({ "role": "user", "content": result_buf }));
                    continue;
                }
            }
        }

        let tool_calls = msg.get("tool_calls").and_then(|t| t.as_array()).cloned().unwrap_or_default();
        if tool_calls.is_empty() {
            bridge.emit_progress("done", "Finalizando resposta...");
            if text_content.trim().is_empty() {
                return Err(empty_reply_error(provider, model, &v, &tool_actions));
            }
            return Ok(json!({
                "ok": true,
                "output": text_content,
                "toolActions": tool_actions,
                "traceLog": trace_log,
                "previewHtml": preview_html
            }));
        }

        messages.push(msg);
        for call in tool_calls {
            let call_id = call.get("id").and_then(|x| x.as_str()).unwrap_or("");
            let func = call.get("function").cloned().unwrap_or_else(|| json!({}));
            let name = func.get("name").and_then(|x| x.as_str()).unwrap_or("");
            let args_raw = func.get("arguments").and_then(|x| x.as_str()).unwrap_or("{}");
            let parsed_args: Result<Value, _> = if args_raw.trim().is_empty() { Ok(json!({})) } else { serde_json::from_str(args_raw) };
            let args = match parsed_args {
                Ok(v) => { syntax_failures = 0; v }
                Err(_) => {
                    syntax_failures += 1;
                    trace_log.push(format!("Auto-correcao JSON nativo ({syntax_failures}/2)"));
                    if syntax_failures > 2 {
                        return Err(AiCallErr::cascade("Modelo falhou 2x no JSON de argumentos."));
                    }
                    messages.push(json!({
                        "role": "tool",
                        "tool_call_id": call_id,
                        "content": "{\"error\":\"Argumentos JSON invalidos. Corrija e tente novamente.\"}"
                    }));
                    continue;
                }
            };
            let result = exec_ai_tool(root, prefix, saf_mode, bridge, name, &args, env_json, &mut tool_actions, &mut trace_log, &mut preview_html, &mut discovered_mcp);
            messages.push(json!({ "role": "tool", "tool_call_id": call_id, "content": result }));
        }
    }
    Err(AiCallErr::cascade("Muitas etapas seguidas neste modelo."))
}

fn call_anthropic_with_tools(
    base_url: &str,
    api_key: &str,
    model: &str,
    system_instruction: &str,
    history_json: &str,
    workspace_dir: &str,
    prefix_dir: &str,
    env_json: &str,
    bridge: &mut JniBridge,
) -> Result<Value, AiCallErr> {
    if api_key.trim().is_empty() {
        return Err(AiCallErr::fatal("Chave ANTHROPIC_API_KEY ausente."));
    }
    let saf_mode = workspace_dir.starts_with("saf://");
    let root = Path::new(workspace_dir);
    let prefix = Path::new(prefix_dir);
    if !saf_mode { let _ = fs::create_dir_all(root); }
    let _ = fs::create_dir_all(prefix);

    let mut messages: Vec<Value> = Vec::new();
    let parsed: Value = serde_json::from_str(history_json).unwrap_or_else(|_| json!([]));
    if let Some(arr) = parsed.as_array() {
        for m in arr {
            let role = m.get("role").and_then(|v| v.as_str()).unwrap_or("user");
            let text = m.get("text").and_then(|v| v.as_str()).unwrap_or("");
            let mapped_role = if role == "model" || role == "assistant" { "assistant" } else { "user" };
            messages.push(json!({ "role": mapped_role, "content": text }));
        }
    }

    let endpoint = format!("{}/messages", base_url.trim_end_matches('/'));
    let agent = ureq::AgentBuilder::new().timeout_connect(Duration::from_secs(20)).timeout_read(Duration::from_secs(90)).build();
    let mut discovered_mcp = mcp_load_cached_or_discover(prefix);
    let mut use_text_tags = !load_model_native_tools_flag(prefix, "anthropic", model);
    let mut syntax_failures = 0usize;
    let mut tool_actions = Vec::new();
    let mut trace_log = Vec::new();
    let mut preview_html: Option<String> = None;

    for round in 0..MAX_TOOL_ROUNDS {
        let think_msg = if round == 0 {
            format!("Pensando com {model} (Anthropic)...")
        } else {
            format!("Continuando ({model} · etapa {})...", round + 1)
        };
        bridge.emit_progress("thinking", &think_msg);
        trace_log.push(think_msg);

        let sys_final = if use_text_tags {
            build_tag_mode_system(system_instruction, &discovered_mcp)
        } else {
            system_instruction.to_string()
        };
        let mut body = json!({
            "model": model,
            "max_tokens": 4096,
            "messages": messages
        });
        if !use_text_tags {
            body["tools"] = anthropic_format_tools(&discovered_mcp);
        }
        if !sys_final.trim().is_empty() {
            body["system"] = json!(sys_final);
        }

        let v: Value = match agent
            .post(&endpoint)
            .set("x-api-key", api_key.trim())
            .set("anthropic-version", "2023-06-01")
            .set("Content-Type", "application/json")
            .send_json(body)
        {
            Ok(r) => r.into_json().map_err(|_| AiCallErr::cascade("Resposta incompleta da API Anthropic."))?,
            Err(ureq::Error::Status(code, r)) => {
                let raw = r.into_string().unwrap_or_default();
                if !use_text_tags && is_tools_400_error(code, &raw) {
                    save_model_native_tools_flag(prefix, "anthropic", model, false);
                    use_text_tags = true;
                    trace_log.push(format!("{model}: erro {code} em tools -> alternado para tags <tool>"));
                    continue;
                }
                let msg = humanize_status_error(code, &raw);
                return Err(if is_retryable_status(code) { AiCallErr::cascade(msg) } else { AiCallErr::fatal(msg) });
            }
            Err(err) => return Err(AiCallErr::cascade(humanize_network_error(&err))),
        };

        let blocks = v.get("content").and_then(|c| c.as_array()).cloned().unwrap_or_default();
        let mut tool_uses = Vec::new();
        let mut text_out = String::new();
        for b in &blocks {
            match b.get("type").and_then(|t| t.as_str()).unwrap_or("") {
                "tool_use" => tool_uses.push(b.clone()),
                "text" => if let Some(t) = b.get("text").and_then(|x| x.as_str()) { text_out.push_str(t); },
                _ => {}
            }
        }

        if use_text_tags {
            match parse_tool_tags(&text_out, &discovered_mcp) {
                ParsedTags::None => {
                    bridge.emit_progress("done", "Finalizando resposta...");
                    if text_out.trim().is_empty() {
                        return Err(empty_reply_error("Anthropic", model, &v, &tool_actions));
                    }
                    return Ok(json!({
                        "ok": true,
                        "output": text_out,
                        "toolActions": tool_actions,
                        "traceLog": trace_log,
                        "previewHtml": preview_html
                    }));
                }
                ParsedTags::Invalid(why) => {
                    syntax_failures += 1;
                    trace_log.push(format!("Auto-correcao de tag ({syntax_failures}/2): {why}"));
                    if syntax_failures > 2 {
                        return Err(AiCallErr::cascade("Modelo falhou 2x no formato <tool>."));
                    }
                    messages.push(json!({ "role": "assistant", "content": text_out }));
                    messages.push(json!({
                        "role": "user",
                        "content": format!("Formato invalido ({why}). Tente novamente usando JSON valido em <tool>{{\"name\":\"...\",\"arguments\":{{...}}}}</tool>.")
                    }));
                    continue;
                }
                ParsedTags::Calls(calls) => {
                    syntax_failures = 0;
                    messages.push(json!({ "role": "assistant", "content": text_out }));
                    let mut result_buf = String::new();
                    for (tname, targs) in calls {
                        let res = exec_ai_tool(root, prefix, saf_mode, bridge, &tname, &targs, env_json, &mut tool_actions, &mut trace_log, &mut preview_html, &mut discovered_mcp);
                        result_buf.push_str(&format!("<tool_result name=\"{tname}\">{res}</tool_result>\n"));
                    }
                    messages.push(json!({ "role": "user", "content": result_buf }));
                    continue;
                }
            }
        }

        if tool_uses.is_empty() {
            bridge.emit_progress("done", "Finalizando resposta...");
            if text_out.trim().is_empty() {
                return Err(empty_reply_error("Anthropic", model, &v, &tool_actions));
            }
            return Ok(json!({
                "ok": true,
                "output": text_out,
                "toolActions": tool_actions,
                "traceLog": trace_log,
                "previewHtml": preview_html
            }));
        }

        syntax_failures = 0;
        messages.push(json!({ "role": "assistant", "content": blocks }));
        let mut results_blocks = Vec::new();
        for tu in tool_uses {
            let id = tu.get("id").and_then(|x| x.as_str()).unwrap_or("");
            let name = tu.get("name").and_then(|x| x.as_str()).unwrap_or("");
            let args = tu.get("input").cloned().unwrap_or_else(|| json!({}));
            let res_str = exec_ai_tool(root, prefix, saf_mode, bridge, name, &args, env_json, &mut tool_actions, &mut trace_log, &mut preview_html, &mut discovered_mcp);
            results_blocks.push(json!({ "type": "tool_result", "tool_use_id": id, "content": res_str }));
        }
        messages.push(json!({ "role": "user", "content": results_blocks }));
    }
    Err(AiCallErr::cascade("Muitas etapas seguidas neste modelo."))
}

// =========================================================================
// Workspace Archive & Diff Helpers
// =========================================================================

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
    while i < n { ops.push(('-', old_lines[i])); i += 1; }
    while j < m { ops.push(('+', new_lines[j])); j += 1; }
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
            if start > 0 && idx > 2 { out.push_str("...\n"); }
            for k in start..ctx_end {
                out.push(ops[k].0);
                out.push_str(ops[k].1);
                out.push('\n');
                shown += 1;
                if shown >= 260 { out.push_str("... (diff truncado)\n"); break; }
            }
            idx = ctx_end;
        } else { idx += 1; }
    }
    out
}

// =========================================================================
// JNI Entrypoints
// =========================================================================

#[no_mangle]
pub extern "system" fn Java_com_ferrox_studio_NativeCore_execCommand(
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
pub extern "system" fn Java_com_ferrox_studio_NativeCore_callAiAgent<'a>(
    mut env: JNIEnv<'a>,
    _cls: JClass<'a>,
    provider: JString<'a>,
    base_url: JString<'a>,
    api_key: JString<'a>,
    model: JString<'a>,
    system_instruction: JString<'a>,
    history_json: JString<'a>,
    workspace_dir: JString<'a>,
    prefix_dir: JString<'a>,
    env_json: JString<'a>,
    bridge_obj: JObject<'a>,
) -> jstring {
    let prov = jstr_to_string(&mut env, provider);
    let url = jstr_to_string(&mut env, base_url);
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
        match prov.as_str() {
            "gemini" | "" => call_gemini_with_tools(&key, &mdl, &sys, &hist, &ws, &px, &ev, &mut bridge),
            "anthropic" => call_anthropic_with_tools(&url, &key, &mdl, &sys, &hist, &ws, &px, &ev, &mut bridge),
            _ => call_openai_compat_with_tools(&prov, &url, &key, &mdl, &sys, &hist, &ws, &px, &ev, &mut bridge),
        }
    }))
    .unwrap_or_else(|_| Err(AiCallErr::cascade("Erro inesperado no cliente Rust.")));
    match out {
        Ok(val) => string_to_jstr(&mut env, val.to_string()),
        Err(e) => string_to_jstr(&mut env, json!({ "ok": false, "error": e.message, "fallbackNeeded": e.fallback_needed }).to_string()),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_ferrox_studio_NativeCore_callGemini<'a>(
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
        let mut bridge = JniBridge { env: &mut env, obj: &bridge_obj };
        call_gemini_with_tools(&key, &mdl, &sys, &hist, &ws, &px, &ev, &mut bridge)
    }))
    .unwrap_or_else(|_| Err(AiCallErr::cascade("Erro inesperado no cliente Rust.")));
    match out {
        Ok(val) => string_to_jstr(&mut env, val.to_string()),
        Err(e) => string_to_jstr(&mut env, json!({ "ok": false, "error": e.message, "fallbackNeeded": e.fallback_needed }).to_string()),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_ferrox_studio_NativeCore_syncMcpServers(
    mut env: JNIEnv,
    _cls: JClass,
    prefix_dir: JString,
    servers_json: JString,
) -> jstring {
    let px = jstr_to_string(&mut env, prefix_dir);
    let sj = jstr_to_string(&mut env, servers_json);
    let res = catch_unwind(AssertUnwindSafe(|| {
        let prefix = Path::new(&px);
        let etc_dir = prefix.join("etc");
        let tmp_dir = prefix.join("tmp");
        let _ = fs::create_dir_all(&etc_dir);
        let _ = fs::create_dir_all(&tmp_dir);
        let _ = fs::write(etc_dir.join("ferrox_mcp.json"), &sj);
        let servers = load_mcp_servers(prefix);
        let mut report = Vec::new();
        let mut total_tools = 0usize;
        let mut cached = Vec::new();
        for srv in servers.iter().filter(|s| s.enabled) {
            match mcp_list_server_tools(prefix, srv) {
                Ok(tools) => {
                    total_tools += tools.len();
                    report.push(format!("{}: {} ferramenta(s)", srv.name, tools.len()));
                    cached.extend(tools);
                }
                Err(e) => report.push(format!("{}: falha ({e})", srv.name)),
            }
        }
        if let Ok(txt) = serde_json::to_string(&cached) {
            let _ = fs::write(tmp_dir.join("ferrox_mcp_cache.json"), txt);
        }
        let summary = if report.is_empty() {
            "MCP salvo (nenhum servidor ativo).".to_string()
        } else {
            format!("MCP ativo ({total_tools} tools): {}", report.join(" · "))
        };
        json!({ "ok": true, "output": summary }).to_string()
    }))
    .unwrap_or_else(|_| json!({ "ok": false, "error": "Erro ao sincronizar servidores MCP." }).to_string());
    string_to_jstr(&mut env, res)
}

#[no_mangle]
pub extern "system" fn Java_com_ferrox_studio_NativeCore_estimateTokens(
    mut env: JNIEnv,
    _cls: JClass,
    text: JString,
) -> jstring {
    let input = jstr_to_string(&mut env, text);
    let count = catch_unwind(AssertUnwindSafe(|| estimate_tokens_count(&input))).unwrap_or(0);
    string_to_jstr(&mut env, json!({ "ok": true, "tokens": count }).to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_ferrox_studio_NativeCore_computeDiff(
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
pub extern "system" fn Java_com_ferrox_studio_NativeCore_searchFiles(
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
pub extern "system" fn Java_com_ferrox_studio_NativeCore_exportZip(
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
