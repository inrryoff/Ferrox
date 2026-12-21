use axum::{
    extract::{
        ws::{Message, WebSocket, WebSocketUpgrade},
        DefaultBodyLimit, State,
    },
    http::{HeaderMap, StatusCode},
    response::{IntoResponse, Json, Response},
    routing::{get, post},
    Router,
};
use futures_util::{SinkExt, StreamExt};
use portable_pty::{native_pty_system, Child, CommandBuilder, MasterPty, PtySize};
use serde::{Deserialize, Serialize};
use std::{
    env,
    fs,
    io::{Read, Write},
    net::{IpAddr, Ipv4Addr, SocketAddr},
    path::PathBuf,
    process::Stdio,
    sync::{
        atomic::{AtomicBool, Ordering},
        Arc,
    },
    time::Duration,
};
use subtle::ConstantTimeEq;
use tokio::{
    io::AsyncReadExt,
    process::Command,
    sync::{broadcast, mpsc, Mutex},
    time::timeout,
};
use uuid::Uuid;

const DEFAULT_PORT: u16 = 8765;
const MAX_OUTPUT_BYTES: usize = 256 * 1024;
const MAX_BODY_BYTES: usize = 128 * 1024;
const MAX_SCROLLBACK_BYTES: usize = 64 * 1024;

struct SharedPty {
    master: Box<dyn MasterPty + Send>,
    writer: Box<dyn Write + Send>,
    child: Box<dyn Child + Send + Sync>,
}

struct AppState {
    token: String,
    port: u16,
    pty: Mutex<Option<SharedPty>>,
    pty_active: AtomicBool,
    output_tx: broadcast::Sender<Vec<u8>>,
    scrollback: Mutex<Vec<u8>>,
    visual_exec_lock: Mutex<()>,
}

#[derive(Serialize)]
struct HealthResponse {
    ok: bool,
    service: &'static str,
    version: &'static str,
    port: u16,
    pty_active: bool,
}

#[derive(Deserialize)]
struct ExecRequest {
    command: String,
    #[serde(default = "default_mode")]
    mode: String,
    #[serde(default)]
    cwd: Option<String>,
    #[serde(default = "default_timeout_secs")]
    timeout_secs: u64,
}

fn default_mode() -> String {
    "visual".to_string()
}

fn default_timeout_secs() -> u64 {
    60
}

#[derive(Serialize)]
struct ExecResponse {
    ok: bool,
    mode: String,
    stdout: String,
    stderr: String,
    exit_code: Option<i32>,
    timed_out: bool,
}

#[derive(Deserialize)]
struct WsControlMessage {
    #[serde(rename = "type")]
    msg_type: String,
    cols: Option<u16>,
    rows: Option<u16>,
    data: Option<String>,
}

fn resolve_shell() -> String {
    let prefix = env::var("PREFIX").unwrap_or_else(|_| "/data/data/com.termux/files/usr".to_string());
    for candidate in [
        format!("{prefix}/bin/bash"),
        format!("{prefix}/bin/zsh"),
        format!("{prefix}/bin/sh"),
        "/system/bin/sh".to_string(),
    ] {
        if PathBuf::from(&candidate).exists() {
            return candidate;
        }
    }
    "/system/bin/sh".to_string()
}

fn load_token() -> Result<String, String> {
    if let Ok(env_tok) = env::var("FERROX_TOKEN") {
        let trimmed = env_tok.trim().to_string();
        if trimmed.len() >= 16 {
            return Ok(trimmed);
        }
    }
    let home = env::var("HOME").unwrap_or_else(|_| "/data/data/com.termux/files/home".to_string());
    let token_path = PathBuf::from(home).join(".ferrox").join("daemon.token");
    if let Ok(raw) = fs::read_to_string(&token_path) {
        let trimmed = raw.trim().to_string();
        if trimmed.len() >= 16 {
            return Ok(trimmed);
        }
    }
    Err(format!(
        "Token ausente. Defina FERROX_TOKEN (>=16 chars) ou execute install.sh para gerar {}",
        token_path.display()
    ))
}

fn constant_time_token_eq(a: &str, b: &str) -> bool {
    if a.len() != b.len() || a.is_empty() {
        return false;
    }
    a.as_bytes().ct_eq(b.as_bytes()).into()
}

fn is_authorized(headers: &HeaderMap, expected_token: &str) -> bool {
    // Reject unexpected browser cross-origin requests (CSWSH/CSRF hardening).
    if let Some(origin) = headers.get("origin").and_then(|v| v.to_str().ok()) {
        let ok_origin = origin == "null"
            || origin.starts_with("http://127.0.0.1")
            || origin.starts_with("http://localhost");
        if !ok_origin {
            return false;
        }
    }

    let Some(auth) = headers.get("authorization").and_then(|v| v.to_str().ok()) else {
        return false;
    };
    let Some(provided) = auth.strip_prefix("Bearer ").map(str::trim) else {
        return false;
    };
    constant_time_token_eq(provided, expected_token)
}

fn unauthorized_response() -> Response {
    (
        StatusCode::UNAUTHORIZED,
        Json(serde_json::json!({
            "ok": false,
            "error": "Unauthorized: header Authorization: Bearer <TOKEN> invalido ou ausente."
        })),
    )
        .into_response()
}

fn strip_ansi(input: &str) -> String {
    let mut out = String::with_capacity(input.len());
    let mut chars = input.chars().peekable();
    while let Some(c) = chars.next() {
        if c == '\x1b' {
            match chars.peek() {
                Some('[') => {
                    chars.next();
                    while let Some(nc) = chars.next() {
                        if ('@'..='~').contains(&nc) {
                            break;
                        }
                    }
                }
                Some(']') => {
                    chars.next();
                    while let Some(nc) = chars.next() {
                        if nc == '\x07' {
                            break;
                        }
                        if nc == '\x1b' && chars.peek() == Some(&'\\') {
                            chars.next();
                            break;
                        }
                    }
                }
                _ => {
                    let _ = chars.next();
                }
            }
        } else if c != '\r' {
            out.push(c);
        }
    }
    out
}

fn truncate_utf8(mut s: String, max_bytes: usize) -> String {
    if s.len() <= max_bytes {
        return s;
    }
    let mut end = max_bytes;
    while !s.is_char_boundary(end) && end > 0 {
        end -= 1;
    }
    s.truncate(end);
    s.push_str("\n... (saida truncada)");
    s
}

async fn ensure_pty(state: &Arc<AppState>) -> Result<(), String> {
    let mut guard = state.pty.lock().await;
    if let Some(existing) = guard.as_mut() {
        if existing.child.try_wait().ok().flatten().is_none() {
            return Ok(());
        }
        *guard = None;
        state.pty_active.store(false, Ordering::SeqCst);
    }

    let pty_system = native_pty_system();
    let pair = pty_system
        .openpty(PtySize {
            rows: 30,
            cols: 80,
            pixel_width: 0,
            pixel_height: 0,
        })
        .map_err(|e| format!("Falha ao abrir PTY: {e}"))?;

    let shell = resolve_shell();
    let home = env::var("HOME").unwrap_or_else(|_| "/data/data/com.termux/files/home".to_string());
    let prefix = env::var("PREFIX").unwrap_or_else(|_| "/data/data/com.termux/files/usr".to_string());
    let mut cmd = CommandBuilder::new(&shell);
    cmd.arg("-l");
    cmd.cwd(&home);
    cmd.env("HOME", &home);
    cmd.env("PREFIX", &prefix);
    cmd.env("TERM", "xterm-256color");
    cmd.env("COLORTERM", "truecolor");
    cmd.env("LANG", "C.UTF-8");
    cmd.env(
        "PATH",
        format!("{prefix}/bin:/system/bin:/system/xbin"),
    );

    let child = pair
        .slave
        .spawn_command(cmd)
        .map_err(|e| format!("Falha ao iniciar shell ({shell}): {e}"))?;
    drop(pair.slave);

    let mut reader = pair
        .master
        .try_clone_reader()
        .map_err(|e| format!("Falha ao clonar reader do PTY: {e}"))?;
    let writer = pair
        .master
        .take_writer()
        .map_err(|e| format!("Falha ao obter writer do PTY: {e}"))?;

    *guard = Some(SharedPty {
        master: pair.master,
        writer,
        child,
    });
    state.pty_active.store(true, Ordering::SeqCst);
    drop(guard);

    let state_reader = Arc::clone(state);
    let rt_handle = tokio::runtime::Handle::current();
    tokio::task::spawn_blocking(move || {
        let mut buf = [0u8; 4096];
        loop {
            match reader.read(&mut buf) {
                Ok(0) => break,
                Ok(n) => {
                    let chunk = buf[..n].to_vec();
                    let _ = state_reader.output_tx.send(chunk.clone());
                    rt_handle.block_on(async {
                        let mut sb = state_reader.scrollback.lock().await;
                        sb.extend_from_slice(&chunk);
                        if sb.len() > MAX_SCROLLBACK_BYTES {
                            let overflow = sb.len() - MAX_SCROLLBACK_BYTES;
                            sb.drain(0..overflow);
                        }
                    });
                }
                Err(_) => break,
            }
        }
        state_reader.pty_active.store(false, Ordering::SeqCst);
    });

    Ok(())
}

async fn write_to_pty(state: &Arc<AppState>, bytes: &[u8]) -> Result<(), String> {
    let mut guard = state.pty.lock().await;
    let pty = guard
        .as_mut()
        .ok_or_else(|| "Sessao PTY nao esta ativa.".to_string())?;
    pty.writer
        .write_all(bytes)
        .map_err(|e| format!("Erro escrevendo no PTY: {e}"))?;
    pty.writer
        .flush()
        .map_err(|e| format!("Erro flush PTY: {e}"))?;
    Ok(())
}

async fn resize_pty(state: &Arc<AppState>, cols: u16, rows: u16) {
    let safe_cols = cols.clamp(20, 400);
    let safe_rows = rows.clamp(5, 200);
    let guard = state.pty.lock().await;
    if let Some(pty) = guard.as_ref() {
        let _ = pty.master.resize(PtySize {
            rows: safe_rows,
            cols: safe_cols,
            pixel_width: 0,
            pixel_height: 0,
        });
    }
}

async fn health_handler(State(state): State<Arc<AppState>>) -> Json<HealthResponse> {
    Json(HealthResponse {
        ok: true,
        service: "ferrox-termux-daemon",
        version: env!("CARGO_PKG_VERSION"),
        port: state.port,
        pty_active: state.pty_active.load(Ordering::SeqCst),
    })
}

async fn ws_terminal_handler(
    ws: WebSocketUpgrade,
    headers: HeaderMap,
    State(state): State<Arc<AppState>>,
) -> Response {
    if !is_authorized(&headers, &state.token) {
        return unauthorized_response();
    }
    ws.on_upgrade(move |socket| handle_terminal_socket(socket, state))
}

async fn handle_terminal_socket(socket: WebSocket, state: Arc<AppState>) {
    if let Err(err) = ensure_pty(&state).await {
        let (mut tx, _) = socket.split();
        let _ = tx.send(Message::Text(format!("\r\n[ferrox-daemon] {err}\r\n").into())).await;
        return;
    }

    let (mut ws_tx, mut ws_rx) = socket.split();
    let mut rx = state.output_tx.subscribe();

    // Send recent scrollback so reconnecting clients see current terminal state.
    let initial = {
        let sb = state.scrollback.lock().await;
        sb.clone()
    };
    if !initial.is_empty() {
        if ws_tx.send(Message::Binary(initial.into())).await.is_err() {
            return;
        }
    }

    let (out_tx, mut out_rx) = mpsc::channel::<Message>(256);

    let send_task = tokio::spawn(async move {
        while let Some(msg) = out_rx.recv().await {
            if ws_tx.send(msg).await.is_err() {
                break;
            }
        }
    });

    let out_tx_pty = out_tx.clone();
    let pty_to_ws = tokio::spawn(async move {
        loop {
            match rx.recv().await {
                Ok(chunk) => {
                    if out_tx_pty.send(Message::Binary(chunk.into())).await.is_err() {
                        break;
                    }
                }
                Err(broadcast::error::RecvError::Lagged(_)) => continue,
                Err(broadcast::error::RecvError::Closed) => break,
            }
        }
    });

    let state_in = Arc::clone(&state);
    let ws_to_pty = tokio::spawn(async move {
        while let Some(Ok(msg)) = ws_rx.next().await {
            match msg {
                Message::Binary(bin) => {
                    let _ = write_to_pty(&state_in, &bin).await;
                }
                Message::Text(text) => {
                    let raw = text.as_str();
                    if raw.starts_with('{') {
                        if let Ok(ctrl) = serde_json::from_str::<WsControlMessage>(raw) {
                            match ctrl.msg_type.as_str() {
                                "resize" => {
                                    if let (Some(c), Some(r)) = (ctrl.cols, ctrl.rows) {
                                        resize_pty(&state_in, c, r).await;
                                    }
                                    continue;
                                }
                                "input" => {
                                    if let Some(d) = ctrl.data {
                                        let _ = write_to_pty(&state_in, d.as_bytes()).await;
                                    }
                                    continue;
                                }
                                _ => {}
                            }
                        }
                    }
                    let _ = write_to_pty(&state_in, raw.as_bytes()).await;
                }
                Message::Ping(payload) => {
                    let _ = out_tx.send(Message::Pong(payload)).await;
                }
                Message::Close(_) => break,
                _ => {}
            }
        }
    });

    tokio::select! {
        _ = pty_to_ws => {}
        _ = ws_to_pty => {}
        _ = send_task => {}
    }
}

async fn exec_handler(
    headers: HeaderMap,
    State(state): State<Arc<AppState>>,
    Json(req): Json<ExecRequest>,
) -> Response {
    if !is_authorized(&headers, &state.token) {
        return unauthorized_response();
    }

    let command = req.command.trim().to_string();
    if command.is_empty() {
        return (
            StatusCode::BAD_REQUEST,
            Json(serde_json::json!({ "ok": false, "error": "Campo 'command' vazio." })),
        )
            .into_response();
    }

    let secs = req.timeout_secs.clamp(5, 300);
    let mode = req.mode.to_lowercase();

    let resp = if mode == "silent" {
        exec_silent(&command, req.cwd.as_deref(), Duration::from_secs(secs)).await
    } else {
        exec_visual(&state, &command, req.cwd.as_deref(), Duration::from_secs(secs)).await
    };

    Json(resp).into_response()
}

async fn exec_silent(command: &str, cwd: Option<&str>, max_wait: Duration) -> ExecResponse {
    let shell = resolve_shell();
    let home = env::var("HOME").unwrap_or_else(|_| "/data/data/com.termux/files/home".to_string());
    let workdir = cwd.filter(|s| !s.trim().is_empty()).unwrap_or(&home);

    let mut cmd = Command::new(&shell);
    cmd.arg("-c")
        .arg(command)
        .current_dir(workdir)
        .stdout(Stdio::piped())
        .stderr(Stdio::piped());

    let mut child = match cmd.spawn() {
        Ok(c) => c,
        Err(e) => {
            return ExecResponse {
                ok: false,
                mode: "silent".to_string(),
                stdout: String::new(),
                stderr: format!("Falha ao executar shell: {e}"),
                exit_code: None,
                timed_out: false,
            };
        }
    };

    let mut out_pipe = child.stdout.take();
    let mut err_pipe = child.stderr.take();

    let out_task = tokio::spawn(async move {
        let mut buf = Vec::new();
        if let Some(ref mut p) = out_pipe {
            let _ = p.take((MAX_OUTPUT_BYTES + 1) as u64).read_to_end(&mut buf).await;
        }
        buf
    });
    let err_task = tokio::spawn(async move {
        let mut buf = Vec::new();
        if let Some(ref mut p) = err_pipe {
            let _ = p.take((MAX_OUTPUT_BYTES + 1) as u64).read_to_end(&mut buf).await;
        }
        buf
    });

    match timeout(max_wait, child.wait()).await {
        Ok(Ok(status)) => {
            let stdout_raw = out_task.await.unwrap_or_default();
            let stderr_raw = err_task.await.unwrap_or_default();
            let stdout = truncate_utf8(String::from_utf8_lossy(&stdout_raw).to_string(), MAX_OUTPUT_BYTES);
            let stderr = truncate_utf8(String::from_utf8_lossy(&stderr_raw).to_string(), MAX_OUTPUT_BYTES);
            ExecResponse {
                ok: status.success(),
                mode: "silent".to_string(),
                stdout,
                stderr,
                exit_code: status.code(),
                timed_out: false,
            }
        }
        Ok(Err(e)) => ExecResponse {
            ok: false,
            mode: "silent".to_string(),
            stdout: String::new(),
            stderr: format!("Erro aguardando processo: {e}"),
            exit_code: None,
            timed_out: false,
        },
        Err(_) => {
            let _ = child.kill().await;
            ExecResponse {
                ok: false,
                mode: "silent".to_string(),
                stdout: String::new(),
                stderr: format!("Comando excedeu o limite de {}s.", max_wait.as_secs()),
                exit_code: None,
                timed_out: true,
            }
        }
    }
}

async fn exec_visual(
    state: &Arc<AppState>,
    command: &str,
    cwd: Option<&str>,
    max_wait: Duration,
) -> ExecResponse {
    // Serialize visual injections so marker boundaries never interleave.
    let _exec_guard = state.visual_exec_lock.lock().await;

    if let Err(err) = ensure_pty(state).await {
        return ExecResponse {
            ok: false,
            mode: "visual".to_string(),
            stdout: String::new(),
            stderr: err,
            exit_code: None,
            timed_out: false,
        };
    }

    let id = Uuid::new_v4().simple().to_string();
    let start_marker = format!("__FRX_S_{id}__");
    let end_marker = format!("__FRX_E_{id}__:");
    let mut rx = state.output_tx.subscribe();

    // Split marker strings inside printf arguments so PTY echo does NOT match prematurely!
    let cd_prefix = match cwd.filter(|s| !s.trim().is_empty()) {
        Some(dir) => {
            let escaped = dir.replace('\'', "'\\''");
            format!("cd '{escaped}' && ")
        }
        None => String::new(),
    };
    let injected = format!(
        "printf '\\n__FRX_%s_%s__\\n' 'S' '{id}'; {cd_prefix}{{ {command} ; }}; __frx_rc=$?; printf '\\n__FRX_%s_%s__:%s\\n' 'E' '{id}' \"$__frx_rc\"\n"
    );

    if let Err(err) = write_to_pty(state, injected.as_bytes()).await {
        return ExecResponse {
            ok: false,
            mode: "visual".to_string(),
            stdout: String::new(),
            stderr: err,
            exit_code: None,
            timed_out: false,
        };
    }

    let mut buffer = String::new();
    let mut exit_code: Option<i32> = None;
    let mut captured_output = String::new();
    let mut timed_out = false;

    let collect = timeout(max_wait, async {
        loop {
            match rx.recv().await {
                Ok(chunk) => {
                    buffer.push_str(&String::from_utf8_lossy(&chunk));
                    if buffer.len() > MAX_OUTPUT_BYTES * 2 {
                        let overflow = buffer.len() - MAX_OUTPUT_BYTES * 2;
                        let mut cut = overflow;
                        while !buffer.is_char_boundary(cut) && cut < buffer.len() {
                            cut += 1;
                        }
                        buffer.drain(0..cut);
                    }
                    let clean = strip_ansi(&buffer);
                    if let Some(s_idx) = clean.find(&start_marker) {
                        let after_start = &clean[s_idx + start_marker.len()..];
                        let after_start = after_start.strip_prefix('\n').unwrap_or(after_start);
                        if let Some(e_idx) = after_start.find(&end_marker) {
                            captured_output = after_start[..e_idx].trim_matches('\n').to_string();
                            let code_tail = &after_start[e_idx + end_marker.len()..];
                            let code_line = code_tail.lines().next().unwrap_or("").trim();
                            if !code_line.is_empty() {
                                exit_code = code_line.parse::<i32>().ok();
                                break;
                            }
                        }
                    }
                }
                Err(broadcast::error::RecvError::Lagged(_)) => continue,
                Err(broadcast::error::RecvError::Closed) => break,
            }
        }
    })
    .await;

    if collect.is_err() {
        timed_out = true;
        captured_output = strip_ansi(&buffer);
    }

    let ok = !timed_out && exit_code == Some(0);
    ExecResponse {
        ok,
        mode: "visual".to_string(),
        stdout: truncate_utf8(captured_output, MAX_OUTPUT_BYTES),
        stderr: if timed_out {
            format!("Tempo limite de {}s atingido aguardando termino no PTY.", max_wait.as_secs())
        } else {
            String::new()
        },
        exit_code,
        timed_out,
    }
}

#[tokio::main]
async fn main() {
    let port = env::var("FERROX_PORT")
        .ok()
        .and_then(|s| s.trim().parse::<u16>().ok())
        .unwrap_or(DEFAULT_PORT);

    let token = match load_token() {
        Ok(t) => t,
        Err(e) => {
            eprintln!("[ferrox-daemon] {e}");
            std::process::exit(1);
        }
    };

    let (output_tx, _) = broadcast::channel::<Vec<u8>>(512);
    let state = Arc::new(AppState {
        token,
        port,
        pty: Mutex::new(None),
        pty_active: AtomicBool::new(false),
        output_tx,
        scrollback: Mutex::new(Vec::new()),
        visual_exec_lock: Mutex::new(()),
    });

    let app = Router::new()
        .route("/api/health", get(health_handler))
        .route("/api/exec", post(exec_handler))
        .route("/ws/terminal", get(ws_terminal_handler))
        .layer(DefaultBodyLimit::max(MAX_BODY_BYTES))
        .with_state(state);

    // Strictly loopback-only binding.
    let addr = SocketAddr::new(IpAddr::V4(Ipv4Addr::LOCALHOST), port);
    let listener = match tokio::net::TcpListener::bind(addr).await {
        Ok(l) => l,
        Err(e) => {
            eprintln!("[ferrox-daemon] Falha ao abrir porta {addr}: {e}");
            std::process::exit(1);
        }
    };

    println!("[ferrox-daemon] Online em http://{addr} (loopback protegido por Bearer token)");
    if let Err(e) = axum::serve(listener, app).await {
        eprintln!("[ferrox-daemon] Erro no servidor: {e}");
        std::process::exit(1);
    }
}
