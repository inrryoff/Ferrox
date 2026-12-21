# GemAi Studio (`v0.0.3-beta`)

Autor: **Inrry Castro (`inrryoff`)** · Licenca: **GNU GPLv3**

IDE nativa enxuta para Android 7 (API 24) ate Android 17 (`compileSdk = 37`, `targetSdk = 37`) em **Rust (`libgemai_core.so`) + Kotlin / Jetpack Compose**, sem rastreadores e sem telemetria.

## Recursos v0.0.3-beta
- **Terminal PTY real do Termux (`~ $`) + `$PREFIX` (`pkg` / `apt`)**: emulador `termux/termux-app v0.118.3` integrado com ponte para `pkg update`, `pkg search`, `pkg install`, `zip`, `unzip`, `tar`, `sha256sum` em `$PREFIX`.
- **Editor de Codigo**: `Rosemoe/sora-editor` (`0.24.4`) + diff unificado em Rust.
- **IA com Interceptador de Erros**: mensagens claras em portugues para erros de API key, cota, tokens, timeout, rede e modelos, além de selecao de modelo especifico na engrenagem (⚙️).
- **Configuracoes em Tela Cheia (⚙️) & Cofre AES-256-GCM**: secrets e variaveis cifradas no Android Keystore (nunca salvas ou sincronizadas na conta).
- **Historico por Conta Google (GMS)**: `CredentialManager` (gratuito, sem conta de faturamento) + GitHub OAuth PKCE (`AppAuth`), separando sessoes de chat por conta.
- **Arquivos**: importar arquivo/pasta (SAF), criar arquivo/pasta, busca global no workspace e exportar projeto `.zip` via `FileProvider`.
- **Termos GPLv3 & Aba Sobre**: popup inicial de termos e creditos transparentes das bibliotecas livres.
