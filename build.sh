#!/usr/bin/env bash
set -euo pipefail
cd -- "$(dirname -- "$0")"

sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
if [[ -z "$sdk" ]]; then
    echo "Set ANDROID_SDK_ROOT to an Android SDK with platform 34 and build-tools 34.0.0." >&2
    exit 1
fi
tools="$sdk/build-tools/34.0.0"
platform="$sdk/platforms/android-34/android.jar"
java_bin="${JAVA_HOME:+$JAVA_HOME/bin/}"
export PATH="${java_bin:+$java_bin:}$PATH"

mkdir -p .build
npm --prefix web ci --no-audit --no-fund
work_dir="$(mktemp -d .build/package.XXXXXXXX)"
trap 'rm -rf -- "$work_dir"' EXIT
mkdir "$work_dir/classes" "$work_dir/dex" "$work_dir/generated"
mkdir -p "$work_dir/assets/markdown"
npm --prefix web run build -- --outdir="$PWD/$work_dir/assets/markdown"
cp web/index.html web/reader.css "$work_dir/assets/markdown/"

mkdir -p .build/dependencies "$work_dir/lib"
dependencies=()
while read -r hash repository path; do
    [[ -n "$hash" && "$hash" != \#* ]] || continue
    name="${path##*/}"
    cached="$PWD/.build/dependencies/$name"
    if [[ ! -f "$cached" ]] || ! sha256sum --check --status <<< "$hash  $cached"; then
        case "$repository" in
            # The BOOX repository uses legacy TLS parameters. The lock file pins the artifact hash.
            boox) url=https://repo.boox.com/repository/maven-public; tls=(--ciphers 'DEFAULT@SECLEVEL=1') ;;
            central) url=https://repo.maven.apache.org/maven2; tls=() ;;
            *) exit 1 ;;
        esac
        download="$work_dir/$name"
        curl --proto '=https' --fail --silent --show-error --location --max-time 60 \
            "${tls[@]}" "$url/$path" -o "$download"
        sha256sum --check <<< "$hash  $download"
        mv -- "$download" "$cached"
    fi
    if [[ "$name" == *.aar ]]; then
        extracted="$PWD/$work_dir/${name%.aar}"
        mkdir "$extracted"
        (cd "$extracted" && jar xf "$cached" classes.jar jni)
        dependencies+=("$extracted/classes.jar")
        if [[ -d "$extracted/jni" ]]; then
            cp -Rn "$extracted/jni/." "$work_dir/lib/"
        fi
    else
        dependencies+=("$cached")
    fi
done < tools/boox-dependencies.txt
classpath="$platform"
for dependency in "${dependencies[@]}"; do
    classpath="$classpath:$dependency"
done

"$tools/aapt2" compile --dir app/res -o "$work_dir/resources.zip"
"$tools/aapt2" link -I "$platform" --manifest app/AndroidManifest.xml \
    -A "$work_dir/assets" --java "$work_dir/generated" -o "$work_dir/unsigned.apk" "$work_dir/resources.zip"
javac --release 8 -encoding UTF-8 -classpath "$classpath" \
    -d "$work_dir/classes" app/java/de/inkboard/*.java "$work_dir/generated/de/inkboard/R.java"
jar --create --file "$work_dir/classes.jar" -C "$work_dir/classes" .
"$tools/d8" --lib "$platform" --min-api 31 --release \
    --output "$work_dir/dex" "$work_dir/classes.jar" "${dependencies[@]}"
apk="$PWD/$work_dir/unsigned.apk"
(cd "$work_dir/dex" && "$tools/aapt" add "$apk" classes*.dex)
(cd "$work_dir" && "$tools/aapt" add "$apk" lib/*/*.so)
"$tools/zipalign" -f 4 "$apk" "$work_dir/aligned.apk"

key=.build/local-signing.p12
if [[ ! -f "$key" ]]; then
    keytool -genkeypair -keystore "$key" -storepass android -alias inkboard \
        -keyalg RSA -keysize 2048 -validity 10000 -dname 'CN=Inkboard Local Build'
    chmod 600 "$key"
fi
"$tools/apksigner" sign --ks "$key" --ks-pass pass:android \
    --v4-signing-enabled false --out "$work_dir/Inkboard.apk" "$work_dir/aligned.apk"
"$tools/apksigner" verify --verbose "$work_dir/Inkboard.apk"
mv -- "$work_dir/Inkboard.apk" Inkboard.apk
