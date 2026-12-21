# Ferrox (`v0.1.0-beta`)

**Pacote Android:** `com.ferrox.studio` · **Licenca:** GNU GPLv3 · **Autor:** Inrry Castro (`inrryoff`)

IDE Android nativa em **Rust (`libferrox_core.so`) + Kotlin / Jetpack Compose** (Android 7 API 24 ate Android 17 `targetSdk = 37`), otimizada com **R8 Full Mode**, **ProfileInstaller (ART AOT)** e inicializacao assincrona sem bloqueio na thread principal.

## Recursos principais
- **Git nativo em Rust (`git`)**: `init`, `status`, `add`, `commit`, `log`, `branch`, `remote`, `clone`, `pull` e `push` (via GitHub REST/Git Data API com Device Flow ou `GITHUB_TOKEN`).
- **Terminal PTY Real (`termux-app v0.118.3`)**: prompt compacto `~ $`, ponte `$PREFIX` com `pkg` / `apt` / `git` / `zip` / `unzip` / `tar` / `sha256sum`.
- **Editor de Codigo (`Sora Editor 0.24.4`)**: realce de sintaxe nativo por linguagem, painel lateral expansivel estilo VSCode/Acode, icones personalizados e estado vazio ao salvar/fechar.
- **Diretorio Compartilhado Direto (SAF)**: monta qualquer pasta do aparelho sem copiar arquivos e sem limite de itens.
- **Seguranca & Contas**: Cofre **AES-256-GCM** no Android Keystore, **GitHub Device Flow** (sem `client_secret` no APK) e **Google Credential Manager (GMS)** gratuito.
