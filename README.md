# Ferrox (`v0.1.0-beta`) — Live Terminal Hibrido

**Pacote Android:** `com.ferrox.studio` · **Target SDK:** `37` (Android 7–17) · **Licenca:** GNU GPLv3 · **Autor:** Inrry Castro (`inrryoff`)

Arquitetura **Live Terminal Hibrido**:
- **Backend real no Termux (`termux-daemon/`):** Servidor leve em Rust (`axum 0.8` + `tokio` + `portable-pty 0.9`) escutando exclusivamente em `127.0.0.1:8765`, protegido por token Bearer (`Authorization: Bearer <TOKEN>`).
- **Rota WebSocket (`/ws/terminal`):** PTY real (`bash`/`zsh`), streaming ANSI bidirecional e `SIGWINCH` resize dinamico.
- **Rota HTTP (`/api/exec`):** Suporta modo **`visual`** (injecao no PTY com marcadores divididos para evitar eco) e modo **`silent`** (subprocesso em background), retornando JSON estruturado para Function Calling da IA.
- **Health Check (`GET /api/health`):** Verifica se o daemon esta ativo; se offline, o app dispara `com.termux.RUN_COMMAND` em segundo plano (`BACKGROUND = true`).

## Setup rapido no Termux (uma unica vez)
```bash
bash ~/GemAi-Studio/termux-daemon/install.sh
```
Copie o token exibido e salve em **Ferrox -> Configuracoes -> Cofre -> `TERMUX_DAEMON_TOKEN`**.
