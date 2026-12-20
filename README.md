# GemAi Studio — `v0.0.1-beta`

IDE mobile nativa em **Rust (`libgemai_core.so`) + Kotlin / Jetpack Compose** para **Android 7.0 (API 24) ate Android 15 (`compileSdk 35` / `targetSdk 35`)**, integrando bibliotecas open source **diretamente dentro do APK** — sem rastreadores e sem ficar pulando entre aplicativos.

## Modulos Integrados no APK
- **Core / IA / Diff / Arquivos (Rust):** cliente HTTPS da API do Gemini (Interactions API com `list_files`, `read_file`, `write_file`, `run_command`), contagem de tokens, diff unificado, `tar`/`zip`/`unzip`/`gzip`/`sha256sum`/`grep` e coringas `*` / `?`.
- **Editor de Codigo (`Rosemoe/sora-editor 0.24.7`):** editor nativo com numeracao de linhas, desfazer/refazer, barra de simbolos, diff em Rust antes de salvar, envio ao Chat com estimativa de tokens e Preview HTML.
- **Terminal Embutido (`termux/termux-app v0.118.3`):** `TerminalView` + `TerminalSession` + PTY real (`libtermux.so`) rodando dentro do app com barra de teclas (`ESC`, `TAB`, `CTRL`, `ALT`, setas, `*`, `|`, `&&`, `>`) + alternancia interna **PTY / Rust** para comandos de compactacao.
- **Markdown Viewer (`noties/markwon 4.6.2`):** GFM nativo (tabelas, riscado, checklists, citacoes) + cartoes de codigo com botoes **Preview**, **Editor**, **Salvar** e **Copiar**.
- **Secrets & OAuth (`Android Keystore AES-256-GCM` + `openid/appauth-android 0.11.1`):** cofre cifrado por hardware + OAuth 2.0 PKCE em Custom Tabs (sem segredos no codigo).

## Permissoes (minimo privilegio)
- `INTERNET`: chamadas HTTPS a API do Gemini e fluxos OAuth.
- Armazenamento via **Storage Access Framework** (`OpenDocument` / `OpenDocumentTree`) — sem `MANAGE_EXTERNAL_STORAGE` e com `allowBackup="false"`.

## Build no GitHub Actions
1. Configure em *Settings -> Secrets and variables -> Actions*:
   - `GEMINI_API_KEY` (opcional — tambem configuravel no Cofre do app)
   - `GOOGLE_WEB_CLIENT_ID` (opcional — login Google)
   - `GITHUB_OAUTH_CLIENT_ID` (opcional — OAuth PKCE GitHub)
2. Faca push para `main`. O workflow `.github/workflows/build-apk.yml` baixa automaticamente `termux-app v0.118.3` (`scripts/fetch-termux.sh`), compila o Rust (`arm64-v8a` e `armeabi-v7a`) e gera o artifact **`GemAi-Studio.apk`**.

## Build local (opcional)
```bash
bash scripts/fetch-termux.sh
cd rust-core && cargo ndk -t arm64-v8a -o ../app/src/main/jniLibs build --release && cd ..
gradle assembleDebug
```
