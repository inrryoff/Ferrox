use flate2::read::GzDecoder;
use flate2::write::GzEncoder;
use flate2::Compression;
use jni::objects::{JClass, JString};
use jni::sys::jstring;
use jni::JNIEnv;
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::collections::BTreeMap;
use std::fs::{self, File};
use std::io::{self, Read, Write};
use std::panic::{catch_unwind, AssertUnwindSafe};
use std::path::{Component, Path, PathBuf};
use std::time::Duration;
use tar::{Archive, Builder, EntryType};
use zip::write::SimpleFileOptions;
use zip::{CompressionMethod, ZipArchive, ZipWriter};

const MAX_ARCHIVE_BYTES: u64 = 25 * 1024 * 1024;
const MAX_READ_BYTES: usize = 512 * 1024;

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

fn json_ok(output: String) -> String {
    json!({ "ok": true, "output": output }).to_string()
}

fn json_err(error: impl Into<String>) -> String {
    json!({ "ok": false, "error": error.into() }).to_string()
}

/// Ensures every resolved path remains strictly inside `root`.
/// Blocks `..`, absolute escapes, and symlink escapes.
fn normalize_relative(raw: &str) -> Result<PathBuf, String> {
    let cleaned = raw.trim().replace('\\', "/");
    if cleaned.starts_with('/') {
        return Err("Caminhos absolutos nao sao permitidos.".to_string());
    }
    let mut out = PathBuf::new();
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

fn resolve_confined(root: &Path, raw: &str, must_exist: bool) -> Result<PathBuf, String> {
    fs::create_dir_all(root).map_err(|e| format!("Falha ao preparar workspace: {e}"))?;
    let canon_root = root
        .canonicalize()
        .map_err(|e| format!("Falha ao resolver workspace: {e}"))?;

    let rel = normalize_relative(raw)?;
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
        Err(format!("Arquivo ou pasta nao encontrado: {raw}"))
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

fn collect_files(base: &Path, dir: &Path, out: &mut Vec<PathBuf>) -> Result<(), String> {
    for entry in fs::read_dir(dir).map_err(|e| e.to_string())? {
        let entry = entry.map_err(|e| e.to_string())?;
        let path = entry.path();
        let meta = fs::symlink_metadata(&path).map_err(|e| e.to_string())?;
        if meta.file_type().is_symlink() {
            continue;
        }
        if meta.is_dir() {
            collect_files(base, &path, out)?;
        } else if meta.is_file() {
            out.push(path);
        }
    }
    Ok(())
}

fn create_zip_archive(root: &Path, archive_rel: &str, targets: &[String]) -> Result<String, String> {
    let out_path = resolve_confined(root, archive_rel, false)?;
    if let Some(parent) = out_path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let file = File::create(&out_path).map_err(|e| e.to_string())?;
    let mut writer = ZipWriter::new(file);
    let opts = SimpleFileOptions::default().compression_method(CompressionMethod::Deflated);
    let mut count = 0usize;

    for target in targets {
        let src = resolve_confined(root, target, true)?;
        if src.is_file() {
            let rel = src.strip_prefix(root.canonicalize().map_err(|e| e.to_string())?).unwrap_or(&src);
            let name = rel.to_string_lossy().replace('\\', "/");
            writer.start_file(name, opts).map_err(|e| e.to_string())?;
            let mut f = File::open(&src).map_err(|e| e.to_string())?;
            io::copy(&mut f, &mut writer).map_err(|e| e.to_string())?;
            count += 1;
        } else if src.is_dir() {
            let canon_root = root.canonicalize().map_err(|e| e.to_string())?;
            let mut list = Vec::new();
            collect_files(&canon_root, &src, &mut list)?;
            for item in list {
                let rel = item.strip_prefix(&canon_root).map_err(|e| e.to_string())?;
                let name = rel.to_string_lossy().replace('\\', "/");
                writer.start_file(name, opts).map_err(|e| e.to_string())?;
                let mut f = File::open(&item).map_err(|e| e.to_string())?;
                io::copy(&mut f, &mut writer).map_err(|e| e.to_string())?;
                count += 1;
            }
        }
    }
    writer.finish().map_err(|e| e.to_string())?;
    Ok(format!("ZIP criado: {archive_rel} ({count} arquivos)"))
}

fn extract_zip_archive(root: &Path, archive_rel: &str, dest_rel: &str, list_only: bool) -> Result<String, String> {
    let src = resolve_confined(root, archive_rel, true)?;
    let dest_root = resolve_confined(root, dest_rel, false)?;
    fs::create_dir_all(&dest_root).map_err(|e| e.to_string())?;

    let file = File::open(&src).map_err(|e| e.to_string())?;
    let mut zip = ZipArchive::new(file).map_err(|e| e.to_string())?;
    let mut total: u64 = 0;
    let mut lines = Vec::new();

    for i in 0..zip.len() {
        let mut entry = zip.by_index(i).map_err(|e| e.to_string())?;
        let name = entry.name().to_string();
        let safe_rel = normalize_relative(&name)?;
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
                return Err("Limite de 25 MB excedido na extracao.".to_string());
            }
            if let Some(parent) = target.parent() {
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            let mut out = File::create(&target).map_err(|e| e.to_string())?;
            let copied = io::copy(&mut entry.by_ref().take(MAX_ARCHIVE_BYTES), &mut out).map_err(|e| e.to_string())?;
            lines.push(format!("extraido: {} ({} B)", safe_rel.display(), copied));
        }
    }
    Ok(if lines.is_empty() {
        "Arquivo ZIP vazio.".to_string()
    } else {
        lines.join("\n")
    })
}

fn create_tar_gz(root: &Path, archive_rel: &str, targets: &[String], gzip: bool) -> Result<String, String> {
    let out_path = resolve_confined(root, archive_rel, false)?;
    let canon_root = root.canonicalize().map_err(|e| e.to_string())?;
    let file = File::create(&out_path).map_err(|e| e.to_string())?;
    let mut count = 0usize;

    let mut files = Vec::new();
    for target in targets {
        let src = resolve_confined(root, target, true)?;
        if src.is_file() {
            files.push(src);
        } else if src.is_dir() {
            collect_files(&canon_root, &src, &mut files)?;
        }
    }

    if gzip {
        let enc = GzEncoder::new(file, Compression::default());
        let mut builder = Builder::new(enc);
        for item in &files {
            let rel = item.strip_prefix(&canon_root).map_err(|e| e.to_string())?;
            builder.append_path_with_name(item, rel).map_err(|e| e.to_string())?;
            count += 1;
        }
        builder.into_inner().map_err(|e| e.to_string())?.finish().map_err(|e| e.to_string())?;
    } else {
        let mut builder = Builder::new(file);
        for item in &files {
            let rel = item.strip_prefix(&canon_root).map_err(|e| e.to_string())?;
            builder.append_path_with_name(item, rel).map_err(|e| e.to_string())?;
            count += 1;
        }
        builder.finish().map_err(|e| e.to_string())?;
    }

    Ok(format!("TAR criado: {archive_rel} ({count} arquivos)"))
}

fn extract_tar(root: &Path, archive_rel: &str, dest_rel: &str, gzip: bool, list_only: bool) -> Result<String, String> {
    let src = resolve_confined(root, archive_rel, true)?;
    let dest_root = resolve_confined(root, dest_rel, false)?;
    fs::create_dir_all(&dest_root).map_err(|e| e.to_string())?;
    let file = File::open(&src).map_err(|e| e.to_string())?;

    let mut total: u64 = 0;
    let mut lines = Vec::new();

    let mut process = |reader: &mut dyn Read| -> Result<(), String> {
        let mut archive = Archive::new(reader);
        for entry in archive.entries().map_err(|e| e.to_string())? {
            let mut entry = entry.map_err(|e| e.to_string())?;
            let kind = entry.header().entry_type();
            if kind == EntryType::Symlink || kind == EntryType::Link {
                return Err("Arquivo TAR contem links bloqueados por seguranca.".to_string());
            }
            let raw_path = entry.path().map_err(|e| e.to_string())?.to_string_lossy().to_string();
            let safe_rel = normalize_relative(&raw_path)?;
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
                    return Err("Limite de 25 MB excedido na extracao.".to_string());
                }
                if let Some(parent) = target.parent() {
                    fs::create_dir_all(parent).map_err(|e| e.to_string())?;
                }
                let mut out = File::create(&target).map_err(|e| e.to_string())?;
                io::copy(&mut entry.take(MAX_ARCHIVE_BYTES), &mut out).map_err(|e| e.to_string())?;
                lines.push(format!("extraido: {}", safe_rel.display()));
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
        "Arquivo TAR vazio.".to_string()
    } else {
        lines.join("\n")
    })
}

fn run_command(root_str: &str, command_line: &str, env_json: &str) -> Result<String, String> {
    let root = Path::new(root_str);
    fs::create_dir_all(root).map_err(|e| e.to_string())?;
    let args = split_args(command_line);
    if args.is_empty() {
        return Ok(String::new());
    }
    let env_map: BTreeMap<String, String> = serde_json::from_str(env_json).unwrap_or_default();
    let cmd = args[0].as_str();
    let rest = &args[1..];

    match cmd {
        "help" => Ok(
            "Comandos nativos Rust (Android 7–17 seguro):\n             ls, pwd, cat, head, tail, wc, grep, find\n             mkdir, touch, cp, mv, rm, echo, sha256sum, env\n             tar (-czf|-xzf|-tzf|-cf|-xf|-tf), zip, unzip [-l], gzip, gunzip"
                .to_string(),
        ),
        "pwd" => Ok("/workspace".to_string()),
        "echo" => Ok(rest.join(" ")),
        "env" => {
            if env_map.is_empty() {
                return Ok("(nenhuma variavel configurada no Cofre)".to_string());
            }
            let lines: Vec<String> = env_map
                .iter()
                .map(|(k, v)| {
                    if k.to_uppercase().contains("KEY")
                        || k.to_uppercase().contains("TOKEN")
                        || k.to_uppercase().contains("SECRET")
                    {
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
            let target_arg = rest.iter().find(|a| !a.starts_with('-')).map(|s| s.as_str()).unwrap_or("");
            let dir = resolve_confined(root, target_arg, true)?;
            let mut entries = Vec::new();
            for item in fs::read_dir(&dir).map_err(|e| e.to_string())? {
                let item = item.map_err(|e| e.to_string())?;
                let name = item.file_name().to_string_lossy().to_string();
                if !show_hidden && name.starts_with('.') {
                    continue;
                }
                let meta = fs::symlink_metadata(item.path()).map_err(|e| e.to_string())?;
                let suffix = if meta.is_dir() { "/" } else { "" };
                entries.push(format!("{:>8}  {}{}", meta.len(), name, suffix));
            }
            entries.sort();
            Ok(if entries.is_empty() { "(pasta vazia)".to_string() } else { entries.join("\n") })
        }
        "mkdir" => {
            let targets: Vec<&String> = rest.iter().filter(|a| !a.starts_with('-')).collect();
            if targets.is_empty() {
                return Err("Uso: mkdir <pasta>".to_string());
            }
            for t in targets {
                let p = resolve_confined(root, t, false)?;
                fs::create_dir_all(&p).map_err(|e| e.to_string())?;
            }
            Ok("Pasta criada.".to_string())
        }
        "touch" => {
            let target = rest.first().ok_or("Uso: touch <arquivo>")?;
            let p = resolve_confined(root, target, false)?;
            if let Some(parent) = p.parent() {
                fs::create_dir_all(parent).map_err(|e| e.to_string())?;
            }
            if !p.exists() {
                File::create(&p).map_err(|e| e.to_string())?;
            }
            Ok(format!("OK: {target}"))
        }
        "cat" => {
            let target = rest.first().ok_or("Uso: cat <arquivo>")?;
            let p = resolve_confined(root, target, true)?;
            let mut f = File::open(&p).map_err(|e| e.to_string())?;
            let mut buf = Vec::new();
            f.take(MAX_READ_BYTES as u64).read_to_end(&mut buf).map_err(|e| e.to_string())?;
            Ok(String::from_utf8_lossy(&buf).to_string())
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
            let p = resolve_confined(root, target, true)?;
            let text = fs::read_to_string(&p).map_err(|e| e.to_string())?;
            let lines: Vec<&str> = text.lines().collect();
            let slice = if cmd == "head" {
                &lines[..lines.len().min(n)]
            } else {
                let start = lines.len().saturating_sub(n);
                &lines[start..]
            };
            Ok(slice.join("\n"))
        }
        "wc" => {
            let target = rest.iter().find(|a| !a.starts_with('-')).ok_or("Uso: wc <arquivo>")?;
            let p = resolve_confined(root, target, true)?;
            let text = fs::read_to_string(&p).map_err(|e| e.to_string())?;
            Ok(format!("{} linhas  {} palavras  {} bytes  {target}", text.lines().count(), text.split_whitespace().count(), text.len()))
        }
        "grep" => {
            let pattern = rest.first().ok_or("Uso: grep <texto> <arquivo>")?;
            let target = rest.get(1).ok_or("Uso: grep <texto> <arquivo>")?;
            let p = resolve_confined(root, target, true)?;
            let text = fs::read_to_string(&p).map_err(|e| e.to_string())?;
            let hits: Vec<String> = text
                .lines()
                .enumerate()
                .filter(|(_, l)| l.contains(pattern.as_str()))
                .take(200)
                .map(|(i, l)| format!("{}: {l}", i + 1))
                .collect();
            Ok(if hits.is_empty() { "(sem ocorrencias)".to_string() } else { hits.join("\n") })
        }
        "find" => {
            let start_rel = rest.first().map(|s| s.as_str()).unwrap_or("");
            let start = resolve_confined(root, start_rel, true)?;
            let canon_root = root.canonicalize().map_err(|e| e.to_string())?;
            let mut list = Vec::new();
            collect_files(&canon_root, &start, &mut list)?;
            let mut out: Vec<String> = list
                .into_iter()
                .filter_map(|p| p.strip_prefix(&canon_root).ok().map(|r| r.to_string_lossy().to_string()))
                .collect();
            out.sort();
            Ok(if out.is_empty() { "(nenhum arquivo)".to_string() } else { out.join("\n") })
        }
        "cp" => {
            if rest.len() < 2 {
                return Err("Uso: cp <origem> <destino>".to_string());
            }
            let src = resolve_confined(root, &rest[0], true)?;
            let dst = resolve_confined(root, &rest[1], false)?;
            fs::copy(&src, &dst).map_err(|e| e.to_string())?;
            Ok(format!("Copiado: {} -> {}", rest[0], rest[1]))
        }
        "mv" => {
            if rest.len() < 2 {
                return Err("Uso: mv <origem> <destino>".to_string());
            }
            let src = resolve_confined(root, &rest[0], true)?;
            let dst = resolve_confined(root, &rest[1], false)?;
            fs::rename(&src, &dst).map_err(|e| e.to_string())?;
            Ok(format!("Movido: {} -> {}", rest[0], rest[1]))
        }
        "rm" => {
            let recursive = rest.iter().any(|a| a.starts_with('-') && a.contains('r'));
            let targets: Vec<&String> = rest.iter().filter(|a| !a.starts_with('-')).collect();
            if targets.is_empty() {
                return Err("Uso: rm [-r] <alvo>".to_string());
            }
            let canon_root = root.canonicalize().map_err(|e| e.to_string())?;
            for t in targets {
                let p = resolve_confined(root, t, true)?;
                if p == canon_root {
                    return Err("Nao e permitido remover a raiz do workspace.".to_string());
                }
                if p.is_dir() {
                    if !recursive {
                        return Err("Use rm -r para remover pasta.".to_string());
                    }
                    fs::remove_dir_all(&p).map_err(|e| e.to_string())?;
                } else {
                    fs::remove_file(&p).map_err(|e| e.to_string())?;
                }
            }
            Ok("Removido.".to_string())
        }
        "sha256sum" => {
            let target = rest.first().ok_or("Uso: sha256sum <arquivo>")?;
            let p = resolve_confined(root, target, true)?;
            Ok(format!("{}  {target}", sha256_file(&p)?))
        }
        "gzip" => {
            let target = rest.first().ok_or("Uso: gzip <arquivo>")?;
            let src = resolve_confined(root, target, true)?;
            let out_rel = format!("{target}.gz");
            let dst = resolve_confined(root, &out_rel, false)?;
            let mut input = File::open(&src).map_err(|e| e.to_string())?;
            let out = File::create(&dst).map_err(|e| e.to_string())?;
            let mut enc = GzEncoder::new(out, Compression::default());
            io::copy(&mut input, &mut enc).map_err(|e| e.to_string())?;
            enc.finish().map_err(|e| e.to_string())?;
            Ok(format!("Compactado: {out_rel}"))
        }
        "gunzip" => {
            let target = rest.first().ok_or("Uso: gunzip <arquivo.gz>")?;
            let src = resolve_confined(root, target, true)?;
            let out_rel = target.strip_suffix(".gz").ok_or("O arquivo precisa terminar em .gz")?;
            let dst = resolve_confined(root, out_rel, false)?;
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
            create_zip_archive(root, &rest[0], &rest[1..])
        }
        "unzip" => {
            let list_only = rest.iter().any(|a| a == "-l");
            let pos: Vec<&String> = rest.iter().filter(|a| !a.starts_with('-')).collect();
            let archive = pos.first().ok_or("Uso: unzip [-l] <arquivo.zip> [destino]")?;
            let dest = pos.get(1).map(|s| s.as_str()).unwrap_or("");
            extract_zip_archive(root, archive, dest, list_only)
        }
        "tar" => {
            let flags = rest.first().ok_or("Uso: tar -czf|-xzf|-tzf|-cf|-xf|-tf <arquivo> [alvos...]")?;
            let archive = rest.get(1).ok_or("Informe o arquivo .tar / .tar.gz")?;
            let gzip = flags.contains('z') || archive.ends_with(".gz") || archive.ends_with(".tgz");
            if flags.contains('c') {
                if rest.len() < 3 {
                    return Err("Informe ao menos um arquivo ou pasta.".to_string());
                }
                create_tar_gz(root, archive, &rest[2..], gzip)
            } else if flags.contains('t') {
                extract_tar(root, archive, "", gzip, true)
            } else if flags.contains('x') {
                let dest = rest.get(2).map(|s| s.as_str()).unwrap_or("");
                extract_tar(root, archive, dest, gzip, false)
            } else {
                Err("Use -czf (criar), -xzf (extrair) ou -tzf (listar).".to_string())
            }
        }
        other => Err(format!("Comando nao reconhecido: {other}. Digite 'help' para listar os comandos nativos.")),
    }
}

fn call_gemini_api(api_key: &str, model: &str, system_instruction: &str, history_json: &str) -> Result<String, String> {
    if api_key.trim().is_empty() {
        return Err("Configure GEMINI_API_KEY no Cofre ou no segredo do GitHub Actions.".to_string());
    }
    let parsed: Value = serde_json::from_str(history_json).unwrap_or_else(|_| json!([]));
    let input = if let Some(arr) = parsed.as_array() {
        if arr.len() == 1 {
            json!(arr[0].get("text").and_then(|v| v.as_str()).unwrap_or(""))
        } else {
            let steps: Vec<Value> = arr
                .iter()
                .map(|m| {
                    let role = m.get("role").and_then(|v| v.as_str()).unwrap_or("user");
                    let text = m.get("text").and_then(|v| v.as_str()).unwrap_or("");
                    json!({
                        "type": if role == "assistant" { "model_output" } else { "user_input" },
                        "content": [{ "type": "text", "text": text }]
                    })
                })
                .collect();
            Value::Array(steps)
        }
    } else {
        json!("")
    };

    let mut body = json!({
        "model": model,
        "input": input,
        "store": false
    });
    if !system_instruction.trim().is_empty() {
        body["system_instruction"] = json!(system_instruction);
    }

    let agent = ureq::AgentBuilder::new()
        .timeout_connect(Duration::from_secs(20))
        .timeout_read(Duration::from_secs(90))
        .build();

    let resp = agent
        .post("https://generativelanguage.googleapis.com/v1beta/interactions")
        .set("x-goog-api-key", api_key)
        .set("Content-Type", "application/json")
        .send_json(body);

    match resp {
        Ok(r) => {
            let v: Value = r.into_json().map_err(|e| format!("JSON invalido: {e}"))?;
            if let Some(t) = v.get("output_text").and_then(|x| x.as_str()) {
                if !t.is_empty() {
                    return Ok(t.to_string());
                }
            }
            let mut buf = String::new();
            if let Some(steps) = v.get("steps").and_then(|x| x.as_array()) {
                for step in steps {
                    if step.get("type").and_then(|x| x.as_str()) != Some("model_output") {
                        continue;
                    }
                    if let Some(parts) = step.get("content").and_then(|x| x.as_array()) {
                        for p in parts {
                            if p.get("type").and_then(|x| x.as_str()) == Some("text") {
                                if let Some(t) = p.get("text").and_then(|x| x.as_str()) {
                                    buf.push_str(t);
                                }
                            }
                        }
                    }
                }
            }
            if buf.is_empty() {
                Err("Resposta vazia da API Gemini.".to_string())
            } else {
                Ok(buf)
            }
        }
        Err(ureq::Error::Status(code, resp)) => {
            let msg = resp.into_string().unwrap_or_default();
            match code {
                400 | 403 => Err(format!("Chave recusada ou sem permissao ({code}).")),
                429 => Err("Limite temporario da API (429). Aguarde alguns segundos.".to_string()),
                _ => Err(format!("Erro HTTP {code}: {}", msg.chars().take(180).collect::<String>())),
            }
        }
        Err(e) => Err(format!("Falha de rede: {e}")),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_gemai_studio_NativeCore_execCommand(
    mut env: JNIEnv,
    _cls: JClass,
    workspace_dir: JString,
    command_line: JString,
    env_json: JString,
) -> jstring {
    let ws = jstr_to_string(&mut env, workspace_dir);
    let cmd = jstr_to_string(&mut env, command_line);
    let ev = jstr_to_string(&mut env, env_json);
    let out = catch_unwind(AssertUnwindSafe(|| run_command(&ws, &cmd, &ev)))
        .unwrap_or_else(|_| Err("Erro interno no motor Rust.".to_string()));
    match out {
        Ok(s) => string_to_jstr(&mut env, json_ok(s)),
        Err(e) => string_to_jstr(&mut env, json_err(e)),
    }
}

#[no_mangle]
pub extern "system" fn Java_com_gemai_studio_NativeCore_callGemini(
    mut env: JNIEnv,
    _cls: JClass,
    api_key: JString,
    model: JString,
    system_instruction: JString,
    history_json: JString,
) -> jstring {
    let key = jstr_to_string(&mut env, api_key);
    let mdl = jstr_to_string(&mut env, model);
    let sys = jstr_to_string(&mut env, system_instruction);
    let hist = jstr_to_string(&mut env, history_json);
    let out = catch_unwind(AssertUnwindSafe(|| call_gemini_api(&key, &mdl, &sys, &hist)))
        .unwrap_or_else(|_| Err("Erro interno no cliente Rust.".to_string()));
    match out {
        Ok(s) => string_to_jstr(&mut env, json_ok(s)),
        Err(e) => string_to_jstr(&mut env, json_err(e)),
    }
}
