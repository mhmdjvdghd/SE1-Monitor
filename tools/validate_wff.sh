#!/usr/bin/env bash
# Validate SE1 Monitor's Watch Face Format XML with Google's official WFF XSD validator.
# Usage: tools/validate_wff.sh [path-to-watchface.xml]
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
WATCHFACE_XML="${1:-$ROOT/android/watchface/src/main/res/raw/watchface.xml}"
WORK="${WFF_VALIDATOR_WORKDIR:-$(mktemp -d)}"
COMMIT="97e90252f2a6a05e5abb792d5ac86402e9997c45"
JAVAC="${JAVAC:-$(command -v javac || true)}"
if [ -z "$JAVAC" ] && [ -x /usr/lib/jvm/java-17-openjdk-amd64/bin/javac ]; then
    JAVAC=/usr/lib/jvm/java-17-openjdk-amd64/bin/javac
fi
if [ -z "$JAVAC" ]; then
    echo "ERROR: javac not found (JDK 17 required)" >&2
    exit 1
fi
JAR_TOOL="$(dirname "$JAVAC")/jar"
if [ ! -x "$JAR_TOOL" ]; then
    JAR_TOOL="$(command -v jar)"
fi

mkdir -p "$WORK/lib" "$WORK/classes"
if [ ! -d "$WORK/src-repo" ]; then
    echo "Downloading google/watchface @ $COMMIT (sparse source tarball)..."
    mkdir -p "$WORK/tar"
    curl -fsSL --max-time 120 "https://github.com/google/watchface/archive/${COMMIT}.tar.gz" \
        -o "$WORK/tar/watchface.tar.gz"
    tar -xzf "$WORK/tar/watchface.tar.gz" -C "$WORK/tar"
    mv "$WORK/tar/watchface-${COMMIT}" "$WORK/src-repo"
fi

# Download the four small Java dependencies used by the WFF validator.
dl() {
    local url="$1" out="$2"
    if [ ! -s "$WORK/lib/$out" ]; then
        curl -fsSL --max-time 60 "$url" -o "$WORK/lib/$out"
    fi
}
dl "https://repo1.maven.org/maven2/xml-apis/xml-apis/1.4.01/xml-apis-1.4.01.jar" xml-apis.jar
dl "https://repo1.maven.org/maven2/org/exist-db/thirdparty/xerces/xercesImpl/2.12.0/xercesImpl-2.12.0-xml-schema-1.1.jar" xercesImpl.jar
dl "https://repo1.maven.org/maven2/com/rackspace/eclipse/webtools/sourceediting/org.eclipse.wst.xml.xpath2.processor/2.1.100/org.eclipse.wst.xml.xpath2.processor-2.1.100.jar" xpath2.jar
dl "https://repo1.maven.org/maven2/edu/princeton/cup/java-cup/10k/java-cup-10k.jar" java-cup.jar

rm -rf "$WORK/classes" && mkdir -p "$WORK/classes"
"$JAVAC" -encoding UTF-8 -cp "$WORK/lib/*" -d "$WORK/classes" \
    $(find "$WORK/src-repo/third_party/wff/specification/validator/src/main/java" -name '*.java')
python3 - "$WORK" <<'PY'
import os, sys, zipfile
work = sys.argv[1]
docs = os.path.join(work, "src-repo", "third_party", "wff", "specification", "documents")
res = os.path.join(work, "classes", "watch_face_format_validation")
os.makedirs(res, exist_ok=True)
with zipfile.ZipFile(os.path.join(res, "docs.zip"), "w", zipfile.ZIP_DEFLATED) as zf:
    for base, _dirs, files in os.walk(docs):
        for name in files:
            full = os.path.join(base, name)
            zf.write(full, os.path.relpath(full, docs))
PY
"$JAR_TOOL" cfe "$WORK/wff-validator.jar" com.samsung.watchface.DWFValidationApplication -C "$WORK/classes" .

OUTPUT="$(java -cp "$WORK/wff-validator.jar:$WORK/lib/*" com.samsung.watchface.DWFValidationApplication 1 "$WATCHFACE_XML" 2>&1)"
echo "$OUTPUT"
if ! echo "$OUTPUT" | grep -q "PASSED"; then
    exit 1
fi

# Wear OS' runtime validator also requires integer slotId values (0, 1, ...).
python3 - "$WATCHFACE_XML" <<'PY'
import re
import sys

text = open(sys.argv[1], "r", encoding="utf-8").read()
slots = re.findall(r'<ComplicationSlot\b[^>]*\bslotId="([^"]*)"', text)
bad = [slot for slot in slots if not slot.isdigit()]
if not slots:
    print("ERROR: no ComplicationSlot elements found", file=sys.stderr)
    sys.exit(1)
if bad:
    print(f"ERROR: non-integer slotId values are rejected by Wear OS: {bad}", file=sys.stderr)
    sys.exit(1)
if len(slots) > 8:
    print(f"ERROR: too many ComplicationSlots ({len(slots)} > 8)", file=sys.stderr)
    sys.exit(1)
print(f"OK: {len(slots)} integer slotId(s): {', '.join(slots)}")

# Google's Wear OS runtime validator rejects weight="BOLD" (SEMI_BOLD is valid).
allowed_weights = {
    "THIN", "ULTRA_LIGHT", "EXTRA_LIGHT", "LIGHT", "NORMAL", "MEDIUM",
    "SEMI_BOLD", "ULTRA_BOLD", "EXTRA_BOLD", "BLACK", "EXTRA_BLACK",
}
weights = re.findall(r'\bweight="([^"]+)"', text)
bad_weights = sorted({w for w in weights if w not in allowed_weights})
if bad_weights:
    print(f"ERROR: font weight value(s) rejected by Wear OS runtime: {bad_weights}", file=sys.stderr)
    sys.exit(1)
print(f"OK: {len(weights)} font weight(s) valid")
PY
exit 0
