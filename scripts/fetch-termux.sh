#!/usr/bin/env bash
set -euo pipefail

TERMUX_TAG="${TERMUX_TAG:-v0.118.3}"
DEST_DIR="third_party/termux"

if [ -d "$DEST_DIR/terminal-emulator/src" ] && [ -d "$DEST_DIR/terminal-view/src" ] && [ -f "$DEST_DIR/terminal-emulator/build.gradle.kts" ]; then
  echo "Termux $TERMUX_TAG ja preparado em $DEST_DIR"
  exit 0
fi

TMP_DIR="$(mktemp -d)"
trap 'rm -rf "$TMP_DIR"' EXIT

echo "[1/3] Baixando termux/termux-app ($TERMUX_TAG)..."
git clone --depth 1 --branch "$TERMUX_TAG" https://github.com/termux/termux-app.git "$TMP_DIR/termux-app"

rm -rf "$DEST_DIR"
mkdir -p "$DEST_DIR"
cp -r "$TMP_DIR/termux-app/terminal-emulator" "$DEST_DIR/terminal-emulator"
cp -r "$TMP_DIR/termux-app/terminal-view" "$DEST_DIR/terminal-view"
if [ -f "$TMP_DIR/termux-app/app/dev_keystore.jks" ]; then
  cp "$TMP_DIR/termux-app/app/dev_keystore.jks" "app/termux-shared.jks"
  echo "Keystore Termux copiada (dev_keystore.jks -> app/termux-shared.jks)"
elif [ -f "$TMP_DIR/termux-app/app/testkey_untrusted.jks" ]; then
  cp "$TMP_DIR/termux-app/app/testkey_untrusted.jks" "app/termux-shared.jks"
  echo "Keystore Termux copiada (testkey_untrusted.jks -> app/termux-shared.jks)"
fi

echo "[2/3] Ajustando manifests para AGP 8.8 (namespace)..."
for mod in terminal-emulator terminal-view; do
  rm -f "$DEST_DIR/$mod/build.gradle"
  manifest="$DEST_DIR/$mod/src/main/AndroidManifest.xml"
  if [ -f "$manifest" ]; then
    python3 -c '
import re, sys
p = sys.argv[1]
txt = open(p, "r", encoding="utf-8").read()
txt = re.sub(r"\s+package=\"[^\"]*\"", "", txt)
open(p, "w", encoding="utf-8").write(txt)
' "$manifest"
  fi
done

echo "[3/3] Gerando build.gradle.kts para :terminal-emulator e :terminal-view..."
cat > "$DEST_DIR/terminal-emulator/build.gradle.kts" <<'GRADLE'
plugins {
    id("com.android.library")
}

android {
    namespace = "com.termux.terminal"
    compileSdk = 36
    ndkVersion = "27.2.12479018"

    defaultConfig {
        minSdk = 24
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
        externalNativeBuild {
            ndkBuild {
                arguments += listOf("APP_PLATFORM=android-24")
            }
        }
    }

    externalNativeBuild {
        ndkBuild {
            path = file("src/main/jni/Android.mk")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    implementation("androidx.annotation:annotation:1.9.1")
}
GRADLE

cat > "$DEST_DIR/terminal-view/build.gradle.kts" <<'GRADLE'
plugins {
    id("com.android.library")
}

android {
    namespace = "com.termux.view"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    api(project(":terminal-emulator"))
    implementation("androidx.annotation:annotation:1.9.1")
}
GRADLE

APP_MK="$DEST_DIR/terminal-emulator/src/main/jni/Application.mk"
if [ -f "$APP_MK" ]; then
  if ! grep -q "APP_LDFLAGS" "$APP_MK"; then
    printf '\nAPP_LDFLAGS += -Wl,-z,max-page-size=16384\n' >> "$APP_MK"
  fi
fi

echo "Pronto! Modulos Termux integrados em $DEST_DIR"
