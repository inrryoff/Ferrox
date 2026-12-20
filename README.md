# GemAi-Studio (Rust + Kotlin/JNI — Android 7 até 17)

Aplicativo Android focado em programação: motor principal escrito em **Rust** (`libgemai_core.so`) para desempenho leve e seguro em celulares modestos, com camada fina em **Kotlin/Jetpack Compose** apenas para UI, Keystore AES-256-GCM, seletor SAF e Credential Manager (Google OAuth).

## Compatibilidade de SDK

- **minSdk = 24** (Android 7.0 Nougat)
- **compileSdk / targetSdk = 36** (pronto para Android 16/17; quando o SDK 37 estiver estável no runner do GitHub, basta subir `compileSdk = 37` / `targetSdk = 37`)

## O que roda em Rust (`rust-core/src/lib.rs`)

- Terminal sandbox com comandos nativos sem depender de binários externos: `tar`, `zip`, `unzip`, `gzip`, `gunzip`, `ls`, `cat`, `head`, `tail`, `wc`, `grep`, `find`, `cp`, `mv`, `rm`, `mkdir`, `touch`, `sha256sum`, `echo`, `env`.
- Confinamento estrito ao workspace do app + bloqueio de symlinks e limite de 25 MB na extração (proteção contra Zip Slip e zip bomb).
- Cliente HTTPS `ureq` + `rustls` para a API Gemini Interactions.

## O que fica em Kotlin

- `MainActivity.kt`: 4 abas (Chat, Terminal, Arquivos, Cofre).
- `SecurityVault.kt`: cofre AES-256-GCM no Android Keystore (API 24+).
- `GoogleAuthHelper.kt`: login Google via Credential Manager (requer `GOOGLE_WEB_CLIENT_ID`).
- Zero trackers, zero anúncios, `allowBackup="false"`, cleartext HTTP desabilitado.

## Como compilar o APK

1. Crie um repositório vazio no GitHub (`GemAi-Studio`).
2. *(Opcional)* Adicione em **Settings → Secrets → Actions**:
   - `GEMINI_API_KEY`
   - `GOOGLE_WEB_CLIENT_ID`
3. Envie o projeto para a branch `main`. A workflow **Build GemAi-Studio.apk (Rust + Kotlin)** gera `libgemai_core.so` (`arm64-v8a` e `armeabi-v7a`) e publica **`GemAi-Studio.apk`** em **Actions → Artifacts**.
