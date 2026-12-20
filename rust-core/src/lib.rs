use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression;
use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::BTreeMap;
use std::fs::{self, File, OpenOptions};
use std::io::{self, Read, Write};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Component, Path, PathBuf};
use std::time::Duration;
use tar::{Archive, Builder, EntryType};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

const MAX_ARCHIVE_BYTES: u64 = 30 * 1024 * 1024;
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

/// Ensures every resolved path remains strictly inside `root`.
/// Blocks `..` escape, absolute paths, and symlinks.
fn normalize_relative(base_rel: &str, raw: &str) -> Result<PathBuf, String> {
    let cleaned = raw.trim().replace('\\', "/");
    if cleaned.starts_with('/') {
        return Err("Caminhos absolutos nao sao permitidos.".to_string());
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

fn rel_to_string(p: &Path) -> String {
    p.to_string_lossy().replace('\\', "/")
}

fn resolve_confined(root: &Path, cwd_rel: &str, raw: &str, must_exist: bool) -> Result<PathBuf, String> {
    fs::create_dir_all(root).map_err(|e| format!("Falha ao preparar workspace: {e}"))?;
    let canon_root = root
        .canonicalize()
        .map_err(|e| format!("Falha ao resolver workspace: {e}"))?;

    let rel = normalize_relative(cwd_rel, raw)?;
    let candidate = if rel.as_os_str().is_empty() {
        canon_root.clone()
    } else {
        canon_root.join(&rel)
    };

    if candidate.exists() {
        let meta = fs::symlink_metadata(&candidate).map_err(|e| e.to_string())?;
        if meta.file_type().is_symlink() {
            return Err("Links simbolicos nao sao permitidos por seguranca.".to_string());
        }
        let canon = candidate.canonicalize().map_err(|e| e.to_string())?;
        if canon != canon_root && !canon.starts_with(&canon_root) {
            return Err("Acesso fora do workspace bloqueado.".to_string());
        }
        Ok(canon)
    } else if must_exist {
        Err(format!("Nao encontrado: {raw}"))
    } else {
        if let Some(parent) = candidate.parent() {
            if parent.exists() {
                let cp = parent.canonicalize().map_err(|e| e.to_string())?;
                if cp != canon_root && !cp.starts_with(&canon_root) {
                    return Err("Acesso fora do workspace bloqueado.".to_string());
                }
            }
        }
        Ok(candidate)
    }
}

/// Simple safe wildcard matcher supporting `*` and `?`
fn glob_match(pattern: &str, text: &str) -> bool {
    let p: Vec<char> = pattern.chars().collect();
    let t: Vec<char> = text.chars().collect();
    let (mut pi, mut ti) = (0usize, 0usize);
    let mut star_idx: Option<usize> = None;
    let mut match_idx = 0usize;

    while ti < t.len() {
        if pi < p.len() && (p[pi] == '?' || p[pi] == t[ti]) {
            pi += 1;
            ti += 1;
        } else if pi < p.len() && p[pi] == '*' {
            star_idx = Some(pi);
            match_idx = ti;
            pi += 1;
        } else if let Some(si) = star_idx {
            pi = si + 1;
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
    let (dir_part, pat_part) = match arg.rfind('/') {
        Some(idx) => (&arg[..idx], &arg[idx + 1..]),
        None => ("", arg),
    };
    let dir_path = match resolve_confined(root, cwd_rel, dir_part, true) {
        Ok(p) if p.is_dir() => p,
        _ => return vec![arg.to_string()],
    };
    let mut matched = Vec::new();
    if let Ok(rd) = fs::read_dir(&dir_path) {
        for entry in rd.flatten() {
            let name = entry.file_name().to_string_lossy().to_string();
            if name.starts_with('.') && !pat_part.starts_with('.') {
                continue;
            }
            if glob_match(pat_part, &name) {
                if dir_part.is_empty() {
                    matched.push(name);
                } else {
                    matched.push(format!("{dir_part}/{name}"));
                }
            }
        }
    }
    matched.sort();
    if matched.is_empty() {
        vec![arg.to_string()]
    } else {
        matched
    }
}

fn split_args(cmd: &str) -> Vec<String> {
    let mut args = Vec::new();
    let mut cur = String::new();
    let mut quote: Option<char> = None;
    let mut chars = cmd.chars().peekable();
    while let Some(c) = chars.next() {
        match quote {
            Some(q) if c == q => quote = None,
            Some(_) => cur.push(c),
            None if c == '"' || c == '\'' => quote = Some(c),
            None if c == '\\' => {
                if let Some(next) = chars.next() {
                    cur.push(next);
                }
            }
            None if c.is_whitespace() => {
                if !cur.is_empty() {
                    args.push(std::mem::take(&mut cur));
                }
            }
            None => cur.push(c),
        }
    }
    if !cur.is_empty() {
        args.push(cur);
    }
    args
}

fn split_chained_commands(line: &str) -> Vec<String> {
    let mut parts = Vec::new();
    let mut cur = String::new();
    let mut quote: Option<char> = None;
    let chars: Vec<char> = line.chars().collect();
    let mut i = 0;
    while i < chars.len() {
        let c = chars[i];
        if let Some(q) = quote {
            if c == q {
                quote = None;
            }
            cur.push(c);
            i += 1;
        } else if c == '"' || c == '\'' {
            quote = Some(c);
            cur.push(c);
            i += 1;
        } else if c == '&' && i + 1 < chars.len() && chars[i + 1] == '&' {
            let trimmed = cur.trim().to_string();
            if !trimmed.is_empty() {
                parts.push(trimmed);
            }
            cur.clear();
            i += 2;
        } else if c == ';' {
            let trimmed = cur.trim().to_string();
            if !trimmed.is_empty() {
                parts.push(trimmed);
            }
            cur.clear();
            i += 1;
        } else {
            cur.push(c);
            i += 1;
        }
    }
    let tail = cur.trim().to_string();
    if !tail.is_empty() {
        parts.push(tail);
    }
    parts
}

fn sha256_file(path: &Path) -> Result<String, String> {
    let mut f = File::open(path).map_err(|e| e.to_string())?;
    let mut hasher = Sha256::new();
    let mut buf = [0u8; 8192];
    loop {
        let n = f.read(&mut buf).map_err(|e| e.to_string())?;
        if n == 0 {
            break;
        }
        hasher.update(&buf[..n]);
    }
    Ok(hex::encode(hasher.finalize()))
}

fn collect_files(dir: &Path, out: &mut Vec<PathBuf>, limit: usize) -> Result<(), String> {
    if out.len() >= limit {
        return Ok(());
    }
    let mut items: Vec<PathBuf> = fs::read_dir(dir)
        .map_err(|e| e.to_string())?
        .flatten()
        .map(|e| e.path())
        .collect();
    items.sort();
    for path in items {
        if out.len() >= limit {
            break;
        }
        let meta = match fs::symlink_metadata(&path) {
            Ok(m) => m,
            Err(_) => continue,
        };
        if meta.file_type().is_symlink() {
            continue;
        }
        if meta.is_dir() {
            collect_files(&path, out, limit)?;
        } else if meta.is_file() {
            out.push(path);
        }
    }
    Ok(())
}

fn copy_dir_recursive(src: &Path, dst: &Path) -> Result<usize, String> {
    fs::create_dir_all(dst).map_err(|e| e.to_string())?;
    let mut count = 0usize;
    for entry in fs::read_dir(src).map_err(|e| e.to_string())? {
        let entry = entry.map_err(|e| e.to_string())?;
        let p = entry.path();
        let meta = fs::symlink_metadata(&p).map_err(|e| e.to_string())?;
        if meta.file_type().is_symlink() {
            continue;
        }
        let target = dst.join(entry.file_name());
        if meta.is_dir() {
            count += copy_dir_recursive(&p, &target)?;
        } else if meta.is_file() {
            fs::copy(&p, &target).map_err(|e| e.to_string())?;
            count += 1;
        }
    }
    Ok(count)
}

fn create_zip_archive(root: &Path, cwd_rel: &str, archive_rel: &str, targets: &[String]) -> Result<String, String> {
    let out_path = resolve_confined(root, cwd_rel, archive_rel, false)?;
    if let Some(parent) = out_path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let canon_root = root.canonicalize().map_err(|e| e.to_string())?;
    let file = File::create(&out_path).map_err(|e| e.to_string())?;
    let mut writer = ZipWriter::new(file);
    let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
    let mut count = 0usize;

    for target in targets {
        let src = resolve_confined(root, cwd_rel, target, true)?;
        if src == out_path {
            continue;
        }
        if src.is_file() {
            let rel = src.strip_prefix(&canon_root).unwrap_or(&src);
            writer.start_file(rel_to_string(rel), opts).map_err(|e| e.to_string())?;
            let mut f = File::open(&src).map_err(|e| e.to_string())?;
            io::copy(&mut f, &mut writer).map_err(|e| e.to_string())?;
            count += 1;
        } else if src.is_dir() {
            let mut list = Vec::new();
            collect_files(&src, &mut list, 2000)?;
            for item in list {
                if item == out_path {
                    continue;
                }
                let rel = item.strip_prefix(&canon_root).map_err(|e| e.to_string())?;
                writer.start_file(rel_to_string(rel), opts).map_err(|e| e.to_string())?;
                let mut f = File::open(&item).map_err(|e| e.to_string())?;
                io::copy(&mut f, &mut writer).map_err(|e| e.to_string())?;
                count += 1;
            }
        }
    }
    writer.finish().map_err(|e| e.to_string())?;
    Ok(format!("ZIP criado: {archive_rel} ({count} arquivos)"))
}

fn extract_zip_archive(root: &Path, cwd_rel: &str, archive_rel: &str, dest_rel: &str, list_only: bool) -> Result<String, String> {
    let src = resolve_confined(root, cwd_rel, archive_rel, true)?;
    let dest_root = resolve_confined(root, cwd_rel, dest_rel, false)?;
    if !list_only {
        fs::create_dir_all(&dest_root).map_err(|e| e.to_string())?;
    }

    let file = File::open(&src).map_err(|e| e.to_string())?;
    let mut zip = ZipArchive::new(file).map_err(|e| e.to_string())?;
    let mut total: u64 = 0;
    let mut lines = Vec::new();

    for i in 0..zip.len() {
        let mut entry = zip.by_index(i).map_err(|e| e.to_string())?;
        let name = entry.name().to_string();
        let safe_rel = normalize_relative("", &name)?;
        if list_only {
            lines.push(format!("{:>8}  {}", entry.size(), name));
            continue;
        }
        let target = dest_root.join(&safe_rel);
        if entry.is_dir() {
            fs::create_dir_all(&target).map_err(|e| e.to_string())?;
        } else {
            total = total.saturating_add(entry.size());
            if total > MAX_ARCHIVE_BYTES {
                return Err("Limite de 30 MB excedido na extracao.".to_string());
            }
            if let Some(parent) = target.parent() {
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            let mut out = File::create(&target).map_err(|e| e.to_string())?;
            let copied = io::copy(&mut entry.by_ref().take(MAX_ARCHIVE_BYTES), &mut out).map_err(|e| e.to_string())?;
            lines.push(format!("extraido: {} ({} B)", rel_to_string(&safe_rel), copied));
        }
    }
    Ok(if lines.is_empty() {
        "ZIP vazio.".to_string()
    } else {
        lines.join("\n")
    })
}

fn create_tar(root: &Path, cwd_rel: &str, archive_rel: &str, targets: &[String], gzip: bool) -> Result<String, String> {
    let out_path = resolve_confined(root, cwd_rel, archive_rel, false)?;
    let canon_root = root.canonicalize().map_err(|e| e.to_string())?;
    let file = File::create(&out_path).map_err(|e| e.to_string())?;
    let mut count = 0usize;

    let mut files = Vec::new();
    for target in targets {
        let src = resolve_confined(root, cwd_rel, target, true)?;
        if src.is_file() {
            files.push(src);
        } else if src.is_dir() {
            collect_files(&src, &mut files, 2000)?;
        }
    }

    if gzip {
        let enc = GzEncoder::new(file, Compression::default());
        let mut builder = Builder::new(enc);
        for item in &files {
            if *item == out_path {
                continue;
            }
            let rel = item.strip_prefix(&canon_root).map_err(|e| e.to_string())?;
            builder.append_path_with_name(item, rel).map_err(|e| e.to_string())?;
            count += 1;
        }
        builder.into_inner().map_err(|e| e.to_string())?.finish().map_err(|e| e.to_string())?;
    } else {
        let mut builder = Builder::new(file);
        for item in &files {
            if *item == out_path {
                continue;
            }
            let rel = item.strip_prefix(&canon_root).map_err(|e| e.to_string())?;
            builder.append_path_with_name(item, rel).map_err(|e| e.to_string())?;
            count += 1;
        }
        builder.finish().map_err(|e| e.to_string())?;
    }

    Ok(format!("TAR criado: {archive_rel} ({count} arquivos)"))
}

fn extract_tar(root: &Path, cwd_rel: &str, archive_rel: &str, dest_rel: &str, gzip: bool, list_only: bool) -> Result<String, String> {
    let src = resolve_confined(root, cwd_rel, archive_rel, true)?;
    let dest_root = resolve_confined(root, cwd_rel, dest_rel, false)?;
    if !list_only {
        fs::create_dir_all(&dest_root).map_err(|e| e.to_string())?;
    }
    let file = File::open(&src).map_err(|e| e.to_string())?;
    let mut total: u64 = 0;
    let mut lines = Vec::new();

    let mut process = |reader: &mut dyn Read| -> Result<(), String> {
        let mut archive = Archive::new(reader);
        for entry in archive.entries().map_err(|e| e.to_string())? {
            let mut entry = entry.map_err(|e| e.to_string())?;
            let kind = entry.header().entry_type();
            if kind == EntryType::Symlink || kind == EntryType::Link {
                return Err("TAR contem links bloqueados por seguranca.".to_string());
            }
            let raw_path = entry.path().map_err(|e| e.to_string())?.to_string_lossy().to_string();
            let safe_rel = normalize_relative("", &raw_path)?;
            if list_only {
                lines.push(format!("{:>8}  {}", entry.header().size().unwrap_or(0), raw_path));
                continue;
            }
            let target = dest_root.join(&safe_rel);
            if kind == EntryType::Directory {
                fs::create_dir_all(&target).map_err(|e| e.to_string())?;
            } else if kind == EntryType::Regular {
                let sz = entry.header().size().unwrap_or(0);
                total = total.saturating_add(sz);
                if total > MAX_ARCHIVE_BYTES {
                    return Err("Limite de 30 MB excedido na extracao.".to_string());
                }
                if let Some(parent) = target.parent() {
                    fs::create_dir_all(parent).map_err(|e| e.to_string())?;
                }
                let mut out = File::create(&target).map_err(|e| e.to_string())?;
                io::copy(&mut entry.take(MAX_ARCHIVE_BYTES), &mut out).map_err(|e| e.to_string())?;
                lines.push(format!("extraido: {}", rel_to_string(&safe_rel)));
            }
        }
        Ok(())
    };

    if gzip {
        let mut dec = GzDecoder::new(file);
        process(&mut dec)?;
    } else {
        let mut reader = file;
        process(&mut reader)?;
    }

    Ok(if lines.is_empty() {
        "TAR vazio.".to_string()
    } else {
        lines.join("\n")
    })
}

fn run_single_command(
    root: &Path,
    cwd: &mut String,
    raw_cmd: &str,
    env_map: &BTreeMap<String, String>,
) -> Result<String, String> {
    let mut redirect_path: Option<String> = None;
    let mut append_mode = false;
    let mut effective_cmd = raw_cmd.trim().to_string();

    if let Some(pos) = effective_cmd.find(">>") {
        let left = effective_cmd[..pos].trim().to_string();
        let right = effective_cmd[pos + 2..].trim().to_string();
        if !right.is_empty() {
            effective_cmd = left;
            redirect_path = Some(right);
            append_mode = true;
        }
    } else if let Some(pos) = effective_cmd.find('>') {
        let left = effective_cmd[..pos].trim().to_string();
        let right = effective_cmd[pos + 1..].trim().to_string();
        if !right.is_empty() {
            effective_cmd = left;
            redirect_path = Some(right);
        }
    }

    let raw_args = split_args(&effective_cmd);
    if raw_args.is_empty() {
        return Ok(String::new());
    }

    let cmd = raw_args[0].as_str();
    let mut expanded_args = Vec::new();
    for (i, a) in raw_args[1..].iter().enumerate() {
        // Keep pattern literally for grep's first non-flag argument
        if cmd == "grep" && i == 0 && !a.starts_with('-') {
            expanded_args.push(a.clone());
        } else if a.starts_with('-') {
            expanded_args.push(a.clone());
        } else {
            expanded_args.extend(expand_glob_arg(root, cwd, a));
        }
    }
    let rest = &expanded_args[..];

    let output = match cmd {
        "help" => Ok(
            "Comandos Rust (suporta coringa *, ?, &&, ;, >, >>):\n             ls [-la] [pasta|glob]    cd [pasta]            pwd\n             cat <arq...>             head/tail [-n N]      wc <arq>\n             grep [-ri] <txt> <arq>   find [pasta]          mkdir [-p] <dir>\n             touch <arq>              cp [-r] <o> <d>       mv <o> <d>\n             rm [-rf] <alvo...>       echo <txt>            sha256sum <arq...>\n             tar -czf|-xzf|-tzf|-cf|-xf|-tf <arq> [alvos...]\n             zip <saida.zip> <alvos...>   unzip [-l] <arq.zip> [dest]\n             gzip <arq>               gunzip <arq.gz>       env | clear"
                .to_string(),
        ),
        "pwd" => Ok(if cwd.is_empty() {
            "/workspace".to_string()
        } else {
            format!("/workspace/{cwd}")
        }),
        "cd" => {
            let target = rest.first().map(|s| s.as_str()).unwrap_or("");
            if target.is_empty() || target == "~" || target == "/" {
                cwd.clear();
                return Ok("/workspace".to_string());
            }
            let rel = normalize_relative(cwd, target)?;
            let abs = resolve_confined(root, cwd, target, true)?;
            if !abs.is_dir() {
                return Err(format!("Nao e uma pasta: {target}"));
            }
            *cwd = rel_to_string(&rel);
            Ok(if cwd.is_empty() {
                "/workspace".to_string()
            } else {
                format!("/workspace/{cwd}")
            })
        }
        "echo" => Ok(rest.join(" ")),
        "env" => {
            if env_map.is_empty() {
                return Ok("(nenhuma variavel configurada no Cofre)".to_string());
            }
            let lines: Vec<String> = env_map
                .iter()
                .map(|(k, v)| {
                    let upper = k.to_uppercase();
                    if upper.contains("KEY") || upper.contains("TOKEN") || upper.contains("SECRET") {
                        format!("{k}=***({} chars)", v.len())
                    } else {
                        format!("{k}={v}")
                    }
                })
                .collect();
            Ok(lines.join("\n"))
        }
        "ls" => {
            let show_hidden = rest.iter().any(|a| a.starts_with('-') && a.contains('a'));
            let targets: Vec<&String> = rest.iter().filter(|a| !a.starts_with('-')).collect();
            let mut entries = Vec::new();
            if targets.is_empty() {
                let dir = resolve_confined(root, cwd, "", true)?;
                for item in fs::read_dir(&dir).map_err(|e| e.to_string())? {
                    let item = item.map_err(|e| e.to_string())?;
                    let name = item.file_name().to_string_lossy().to_string();
                    if !show_hidden && name.starts_with('.') {
                        continue;
                    }
                    let meta = fs::symlink_metadata(item.path()).map_err(|e| e.to_string())?;
                    entries.push(format!("{:>8}  {}{}", meta.len(), name, if meta.is_dir() { "/" } else { "" }));
                }
            } else {
                for t in targets {
                    let p = resolve_confined(root, cwd, t, true)?;
                    if p.is_dir() {
                        for item in fs::read_dir(&p).map_err(|e| e.to_string())? {
                            let item = item.map_err(|e| e.to_string())?;
                            let name = item.file_name().to_string_lossy().to_string();
                            if !show_hidden && name.starts_with('.') {
                                continue;
                            }
                            let meta = fs::symlink_metadata(item.path()).map_err(|e| e.to_string())?;
                            entries.push(format!("{:>8}  {}{}", meta.len(), name, if meta.is_dir() { "/" } else { "" }));
                        }
                    } else {
                        let meta = fs::symlink_metadata(&p).map_err(|e| e.to_string())?;
                        entries.push(format!("{:>8}  {t}", meta.len()));
                    }
                }
            }
            entries.sort();
            Ok(if entries.is_empty() { "(pasta vazia)".to_string() } else { entries.join("\n") })
        }
        "mkdir" => {
            let targets: Vec<&String> = rest.iter().filter(|a| !a.starts_with('-')).collect();
            if targets.is_empty() {
                return Err("Uso: mkdir [-p] <pasta>".to_string());
            }
            for t in targets {
                fs::create_dir_all(resolve_confined(root, cwd, t, false)?).map_err(|e| e.to_string())?;
            }
            Ok("Pasta criada.".to_string())
        }
        "touch" => {
            if rest.is_empty() {
                return Err("Uso: touch <arquivo...>".to_string());
            }
            for target in rest {
                let p = resolve_confined(root, cwd, target, false)?;
                if let Some(parent) = p.parent() {
                    fs::create_dir_all(parent).map_err(|e| e.to_string())?;
                }
                if !p.exists() {
                    File::create(&p).map_err(|e| e.to_string())?;
                }
            }
            Ok("OK.".to_string())
        }
        "cat" => {
            if rest.is_empty() {
                return Err("Uso: cat <arquivo...>".to_string());
            }
            let mut combined = Vec::new();
            for target in rest {
                let p = resolve_confined(root, cwd, target, true)?;
                let mut f = File::open(&p).map_err(|e| e.to_string())?;
                let mut buf = Vec::new();
                f.take(MAX_READ_BYTES as u64).read_to_end(&mut buf).map_err(|e| e.to_string())?;
                combined.push(String::from_utf8_lossy(&buf).to_string());
            }
            Ok(combined.join("\n"))
        }
        "head" | "tail" => {
            let mut n = 10usize;
            let mut file_arg: Option<&str> = None;
            let mut iter = rest.iter();
            while let Some(a) = iter.next() {
                if a == "-n" {
                    if let Some(num) = iter.next() {
                        n = num.parse().unwrap_or(10).min(500);
                    }
                } else {
                    file_arg = Some(a.as_str());
                }
            }
            let target = file_arg.ok_or("Uso: head|tail [-n N] <arquivo>")?;
            let text = fs::read_to_string(resolve_confined(root, cwd, target, true)?).map_err(|e| e.to_string())?;
            let lines: Vec<&str> = text.lines().collect();
            let slice = if cmd == "head" {
                &lines[..lines.len().min(n)]
            } else {
                &lines[lines.len().saturating_sub(n)..]
            };
            Ok(slice.join("\n"))
        }
        "wc" => {
            let target = rest.iter().find(|a| !a.starts_with('-')).ok_or("Uso: wc <arquivo>")?;
            let text = fs::read_to_string(resolve_confined(root, cwd, target, true)?).map_err(|e| e.to_string())?;
            Ok(format!("{} linhas  {} palavras  {} bytes  {target}", text.lines().count(), text.split_whitespace().count(), text.len()))
        }
        "grep" => {
            let mut recursive = false;
            let mut ignore_case = false;
            let mut pos = Vec::new();
            for a in rest {
                if a.starts_with('-') && a.len() > 1 {
                    if a.contains('r') || a.contains('R') { recursive = true; }
                    if a.contains('i') { ignore_case = true; }
                } else {
                    pos.push(a.as_str());
                }
            }
            let pattern = *pos.first().ok_or("Uso: grep [-ri] <texto> <arquivo_ou_pasta>")?;
            let needle = if ignore_case { pattern.to_lowercase() } else { pattern.to_string() };
            let targets = if pos.len() > 1 { pos[1..].to_vec() } else { vec![""] };
            let canon_root = root.canonicalize().map_err(|e| e.to_string())?;
            let mut files = Vec::new();
            for t in targets {
                let p = resolve_confined(root, cwd, t, true)?;
                if p.is_dir() && recursive {
                    collect_files(&p, &mut files, 300)?;
                } else if p.is_file() {
                    files.push(p);
                }
            }
            let mut hits = Vec::new();
            for fpath in files {
                if hits.len() >= 200 { break; }
                if let Ok(text) = fs::read_to_string(&fpath) {
                    let rel = fpath.strip_prefix(&canon_root).unwrap_or(&fpath);
                    for (idx, line) in text.lines().enumerate() {
                        let hay = if ignore_case { line.to_lowercase() } else { line.to_string() };
                        if hay.contains(&needle) {
                            hits.push(format!("{}:{}: {line}", rel_to_string(rel), idx + 1));
                            if hits.len() >= 200 { break; }
                        }
                    }
                }
            }
            Ok(if hits.is_empty() { "(sem ocorrencias)".to_string() } else { hits.join("\n") })
        }
        "find" => {
            let start_rel = rest.first().map(|s| s.as_str()).unwrap_or("");
            let start = resolve_confined(root, cwd, start_rel, true)?;
            let canon_root = root.canonicalize().map_err(|e| e.to_string())?;
            let mut list = Vec::new();
            collect_files(&start, &mut list, 500)?;
            let mut out: Vec<String> = list
                .into_iter()
                .filter_map(|p| p.strip_prefix(&canon_root).ok().map(rel_to_string))
                .collect();
            out.sort();
            Ok(if out.is_empty() { "(nenhum arquivo)".to_string() } else { out.join("\n") })
        }
        "cp" => {
            let recursive = rest.iter().any(|a| a.starts_with('-') && a.contains('r'));
            let pos: Vec<&String> = rest.iter().filter(|a| !a.starts_with('-')).collect();
            if pos.len() < 2 {
                return Err("Uso: cp [-r] <origem> <destino>".to_string());
            }
            let src = resolve_confined(root, cwd, pos[0], true)?;
            let dst = resolve_confined(root, cwd, pos[1], false)?;
            if src.is_dir() {
                if !recursive { return Err("Use cp -r para pastas.".to_string()); }
                let n = copy_dir_recursive(&src, &dst)?;
                Ok(format!("Pasta copiada ({n} arquivos)."))
            } else {
                fs::copy(&src, &dst).map_err(|e| e.to_string())?;
                Ok(format!("Copiado: {} -> {}", pos[0], pos[1]))
            }
        }
        "mv" => {
            if rest.len() < 2 {
                return Err("Uso: mv <origem> <destino>".to_string());
            }
            let src = resolve_confined(root, cwd, &rest[0], true)?;
            let dst = resolve_confined(root, cwd, &rest[1], false)?;
            fs::rename(&src, &dst).map_err(|e| e.to_string())?;
            Ok(format!("Movido: {} -> {}", rest[0], rest[1]))
        }
        "rm" => {
            let recursive = rest.iter().any(|a| a.starts_with('-') && a.contains('r'));
            let targets: Vec<&String> = rest.iter().filter(|a| !a.starts_with('-')).collect();
            if targets.is_empty() {
                return Err("Uso: rm [-rf] <alvo...>".to_string());
            }
            let canon_root = root.canonicalize().map_err(|e| e.to_string())?;
            let mut removed = 0usize;
            for t in targets {
                let p = resolve_confined(root, cwd, t, true)?;
                if p == canon_root {
                    return Err("Nao e permitido remover a raiz do workspace.".to_string());
                }
                if p.is_dir() {
                    if !recursive { return Err("Use rm -r para remover pasta.".to_string()); }
                    fs::remove_dir_all(&p).map_err(|e| e.to_string())?;
                } else {
                    fs::remove_file(&p).map_err(|e| e.to_string())?;
                }
                removed += 1;
            }
            Ok(format!("Removido(s): {removed}"))
        }
        "sha256sum" => {
            if rest.is_empty() {
                return Err("Uso: sha256sum <arquivo...>".to_string());
            }
            let mut out = Vec::new();
            for target in rest {
                let p = resolve_confined(root, cwd, target, true)?;
                out.push(format!("{}  {target}", sha256_file(&p)?));
            }
            Ok(out.join("\n"))
        }
        "gzip" => {
            let target = rest.first().ok_or("Uso: gzip <arquivo>")?;
            let src = resolve_confined(root, cwd, target, true)?;
            let out_rel = format!("{target}.gz");
            let dst = resolve_confined(root, cwd, &out_rel, false)?;
            let mut input = File::open(&src).map_err(|e| e.to_string())?;
            let out = File::create(&dst).map_err(|e| e.to_string())?;
            let mut enc = GzEncoder::new(out, Compression::default());
            io::copy(&mut input, &mut enc).map_err(|e| e.to_string())?;
            enc.finish().map_err(|e| e.to_string())?;
            Ok(format!("Compactado: {out_rel}"))
        }
        "gunzip" => {
            let target = rest.first().ok_or("Uso: gunzip <arquivo.gz>")?;
            let src = resolve_confined(root, cwd, target, true)?;
            let out_rel = target.strip_suffix(".gz").ok_or("O arquivo precisa terminar em .gz")?;
            let dst = resolve_confined(root, cwd, out_rel, false)?;
            let input = File::open(&src).map_err(|e| e.to_string())?;
            let mut dec = GzDecoder::new(input);
            let mut out = File::create(&dst).map_err(|e| e.to_string())?;
            io::copy(&mut dec.take(MAX_ARCHIVE_BYTES), &mut out).map_err(|e| e.to_string())?;
            Ok(format!("Descompactado: {out_rel}"))
        }
        "zip" => {
            if rest.len() < 2 {
                return Err("Uso: zip <saida.zip> <arquivo_ou_pasta...>".to_string());
            }
            create_zip_archive(root, cwd, &rest[0], &rest[1..])
        }
        "unzip" => {
            let list_only = rest.iter().any(|a| a == "-l");
            let pos: Vec<&String> = rest.iter().filter(|a| !a.starts_with('-')).collect();
            let archive = pos.first().ok_or("Uso: unzip [-l] <arquivo.zip> [destino]")?;
            let dest = pos.get(1).map(|s| s.as_str()).unwrap_or("");
            extract_zip_archive(root, cwd, archive, dest, list_only)
        }
        "tar" => {
            let flags = rest.first().ok_or("Uso: tar -czf|-xzf|-tzf|-cf|-xf|-tf <arquivo> [alvos...]")?;
            let archive = rest.get(1).ok_or("Informe o arquivo .tar / .tar.gz")?;
            let gzip = flags.contains('z') || archive.ends_with(".gz") || archive.ends_with(".tgz");
            if flags.contains('c') {
                if rest.len() < 3 {
                    return Err("Informe ao menos um arquivo ou pasta.".to_string());
                }
                create_tar(root, cwd, archive, &rest[2..], gzip)
            } else if flags.contains('t') {
                extract_tar(root, cwd, archive, "", gzip, true)
            } else if flags.contains('x') {
                let dest = rest.get(2).map(|s| s.as_str()).unwrap_or("");
                extract_tar(root, cwd, archive, dest, gzip, false)
            } else {
                Err("Use -czf (criar), -xzf (extrair) ou -tzf (listar).".to_string())
            }
        }
        other => Err(format!("Comando nao reconhecido: {other}. Digite 'help'.")),
    }?;

    if let Some(target_rel) = redirect_path {
        let p = resolve_confined(root, cwd, &target_rel, false)?;
        if let Some(parent) = p.parent() {
            fs::create_dir_all(parent).map_err(|e| e.to_string())?;
        }
        let mut f = if append_mode {
            OpenOptions::new().create(true).append(true).open(&p)
        } else {
            File::create(&p)
        }
        .map_err(|e| e.to_string())?;
        writeln!(f, "{output}").map_err(|e| e.to_string())?;
        Ok(format!("Gravado em: {target_rel}"))
    } else {
        Ok(output)
    }
}

fn run_command_chain(root_str: &str, cwd_in: &str, command_line: &str, env_json: &str) -> (bool, String, String) {
    let root = Path::new(root_str);
    let _ = fs::create_dir_all(root);
    let mut cwd = rel_to_string(&normalize_relative("", cwd_in).unwrap_or_default());
    let env_map: BTreeMap<String, String> = serde_json::from_str(env_json).unwrap_or_default();
    let chain = split_chained_commands(command_line);
    if chain.is_empty() {
        return (true, String::new(), cwd);
    }

    let mut outputs = Vec::new();
    for part in chain {
        match run_single_command(root, &mut cwd, &part, &env_map) {
            Ok(out) => {
                if !out.is_empty() {
                    outputs.push(out);
                }
            }
            Err(err) => {
                outputs.push(err);
                return (false, outputs.join("\n"), cwd);
            }
        }
    }
    (true, outputs.join("\n"), cwd)
}

fn workspace_tools() -> Value {
    json!([
        {
            "type": "function",
            "name": "list_files",
            "description": "Lista arquivos e pastas dentro do workspace local do usuario (Android).",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "Subpasta relativa ou vazio para raiz." }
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
                    "path": { "type": "string", "description": "Caminho relativo do arquivo." }
                },
                "required": ["path"]
            }
        },
        {
            "type": "function",
            "name": "write_file",
            "description": "Cria ou sobrescreve um arquivo no workspace (ex: index.html, src/main.rs). Se criar HTML, o Preview do app carrega automaticamente.",
            "parameters": {
                "type": "object",
                "properties": {
                    "path": { "type": "string", "description": "Caminho relativo do arquivo a salvar." },
                    "content": { "type": "string", "description": "Conteudo completo do arquivo." }
                },
                "required": ["path", "content"]
            }
        },
        {
            "type": "function",
            "name": "run_command",
            "description": "Executa um comando seguro no motor Rust do workspace (ls, cat, grep, find, tar, zip, unzip, gzip, sha256sum, suporta * e &&).",
            "parameters": {
                "type": "object",
                "properties": {
                    "command": { "type": "string", "description": "Linha de comando." }
                },
                "required": ["command"]
            }
        }
    ])
}

fn exec_ai_tool(
    root: &Path,
    name: &str,
    args: &Value,
    env_json: &str,
    tool_actions: &mut Vec<String>,
    preview_html: &mut Option<String>,
) -> String {
    match name {
        "list_files" => {
            let sub = args.get("path").and_then(|v| v.as_str()).unwrap_or("");
            tool_actions.push(format!("list_files({})", if sub.is_empty() { "." } else { sub }));
            let start = match resolve_confined(root, "", sub, true) {
                Ok(p) => p,
                Err(e) => return json!({ "error": e }).to_string(),
            };
            let canon_root = match root.canonicalize() {
                Ok(r) => r,
                Err(e) => return json!({ "error": e.to_string() }).to_string(),
            };
            let mut files = Vec::new();
            let _ = collect_files(&start, &mut files, 300);
            let rels: Vec<String> = files
                .into_iter()
                .filter_map(|p| p.strip_prefix(&canon_root).ok().map(rel_to_string))
                .collect();
            json!({ "files": rels }).to_string()
        }
        "read_file" => {
            let rel = args.get("path").and_then(|v| v.as_str()).unwrap_or("");
            tool_actions.push(format!("read_file({rel})"));
            match resolve_confined(root, "", rel, true) {
                Ok(p) => match fs::File::open(&p) {
                    Ok(f) => {
                        let mut buf = Vec::new();
                        let _ = f.take(128 * 1024).read_to_end(&mut buf);
                        json!({ "path": rel, "content": String::from_utf8_lossy(&buf) }).to_string()
                    }
                    Err(e) => json!({ "error": e.to_string() }).to_string(),
                },
                Err(e) => json!({ "error": e }).to_string(),
            }
        }
        "write_file" => {
            let rel = args.get("path").and_then(|v| v.as_str()).unwrap_or("");
            let content = args.get("content").and_then(|v| v.as_str()).unwrap_or("");
            tool_actions.push(format!("write_file({rel})"));
            match resolve_confined(root, "", rel, false) {
                Ok(p) => {
                    if let Some(parent) = p.parent() {
                        let _ = fs::create_dir_all(parent);
                    }
                    match fs::write(&p, content) {
                        Ok(_) => {
                            let lower = rel.to_lowercase();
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
        "run_command" => {
            let cmd = args.get("command").and_then(|v| v.as_str()).unwrap_or("");
            tool_actions.push(format!("run_command({cmd})"));
            let (ok, out, _) = run_command_chain(&root.to_string_lossy(), "", cmd, env_json);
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
    env_json: &str,
) -> Result<Value, String> {
    if api_key.trim().is_empty() {
        return Err("Configure GEMINI_API_KEY no Cofre ou no segredo do GitHub Actions.".to_string());
    }
    let root = Path::new(workspace_dir);
    let _ = fs::create_dir_all(root);

    let parsed: Value = serde_json::from_str(history_json).unwrap_or_else(|_| json!([]));
    let mut input_steps: Vec<Value> = Vec::new();
    if let Some(arr) = parsed.as_array() {
        for m in arr {
            let role = m.get("role").and_then(|v| v.as_str()).unwrap_or("user");
            let text = m.get("text").and_then(|v| v.as_str()).unwrap_or("");
            input_steps.push(json!({
                "type": if role == "assistant" { "model_output" } else { "user_input" },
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
    let mut preview_html: Option<String> = None;

    for _round in 0..MAX_TOOL_ROUNDS {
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
            Ok(r) => r.into_json().map_err(|e| format!("JSON invalido: {e}"))?,
            Err(ureq::Error::Status(code, r)) => {
                let msg = r.into_string().unwrap_or_default();
                return match code {
                    400 | 403 => Err(format!("Chave recusada ou sem permissao ({code}).")),
                    429 => Err("Limite temporario da API (429). Aguarde alguns segundos.".to_string()),
                    _ => Err(format!("Erro HTTP {code}: {}", msg.chars().take(180).collect::<String>())),
                };
            }
            Err(e) => return Err(format!("Falha de rede: {e}")),
        };

        let steps = v.get("steps").and_then(|s| s.as_array()).cloned().unwrap_or_default();
        let mut function_calls = Vec::new();
        for step in &steps {
            if step.get("type").and_then(|t| t.as_str()) == Some("function_call") {
                function_calls.push(step.clone());
            }
        }

        if function_calls.is_empty() {
            let mut text = v.get("output_text").and_then(|x| x.as_str()).unwrap_or("").to_string();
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
                "output": if text.is_empty() { "Acao concluida sem texto adicional.".to_string() } else { text },
                "toolActions": tool_actions,
                "previewHtml": preview_html
            }));
        }

        // Preserve model turn steps (including thought signatures & function_call)
        input_steps.extend(steps);

        // Execute tools locally in Rust sandbox and return function_result steps
        for call in function_calls {
            let call_id = call.get("id").and_then(|x| x.as_str()).unwrap_or("");
            let name = call.get("name").and_then(|x| x.as_str()).unwrap_or("");
            let args = call.get("arguments").cloned().unwrap_or_else(|| json!({}));
            let result = exec_ai_tool(root, name, &args, env_json, &mut tool_actions, &mut preview_html);
            input_steps.push(json!({
                "type": "function_result",
                "call_id": call_id,
                "name": name,
                "result": result
            }));
        }
    }

    Err("Limite de chamadas de ferramentas atingido nesta resposta.".to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_gemai_studio_NativeCore_execCommand(
    mut env: JNIEnv,
    _cls: JClass,
    workspace_dir: JString,
    cwd_rel: JString,
    command_line: JString,
    env_json: JString,
) -> jstring {
    let ws = jstr_to_string(&mut env, workspace_dir);
    let cwd = jstr_to_string(&mut env, cwd_rel);
    let cmd = jstr_to_string(&mut env, command_line);
    let ev = jstr_to_string(&mut env, env_json);
    let out = catch_unwind(AssertUnwindSafe(|| run_command_chain(&ws, &cwd, &cmd, &ev)))
        .unwrap_or_else(|_| (false, "Erro interno no motor Rust.".to_string(), cwd));
    string_to_jstr(&mut env, json!({ "ok": out.0, "output": out.1, "cwd": out.2 }).to_string())
}

#[no_mangle]
pub extern "system" fn Java_com_gemai_studio_NativeCore_callGemini(
    mut env: JNIEnv,
    _cls: JClass,
    api_key: JString,
    model: JString,
    system_instruction: JString,
    history_json: JString,
    workspace_dir: JString,
    env_json: JString,
) -> jstring {
    let key = jstr_to_string(&mut env, api_key);
    let mdl = jstr_to_string(&mut env, model);
    let sys = jstr_to_string(&mut env, system_instruction);
    let hist = jstr_to_string(&mut env, history_json);
    let ws = jstr_to_string(&mut env, workspace_dir);
    let ev = jstr_to_string(&mut env, env_json);
    let out = catch_unwind(AssertUnwindSafe(|| call_gemini_with_tools(&key, &mdl, &sys, &hist, &ws, &ev)))
        .unwrap_or_else(|_| Err("Erro interno no cliente Rust.".to_string()));
    match out {
        Ok(val) => string_to_jstr(&mut env, val.to_string()),
        Err(e) => string_to_jstr(&mut env, json!({ "ok": false, "error": e }).to_string()),
    }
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
        if n > max_lines {
            out.push_str(&format!("... ({} linhas omitidas)\n", n - max_lines));
        }
        for line in new_lines.iter().take(max_lines) {
            out.push('+');
            out.push_str(line);
            out.push('\n');
        }
        if m > max_lines {
            out.push_str(&format!("... ({} linhas omitidas)\n", m - max_lines));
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
