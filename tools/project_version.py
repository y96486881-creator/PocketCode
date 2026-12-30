"""Canonical Android release metadata used by compilation, verification and packaging."""
from pathlib import Path
import re
import xml.etree.ElementTree as ET

MAIN = Path(__file__).resolve().parents[1] / "app/src/main"
manifest = ET.parse(MAIN / "AndroidManifest.xml").getroot()
NS = "{http://schemas.android.com/apk/res/android}"
NAME = manifest.attrib[NS + "versionName"]
CODE = int(manifest.attrib[NS + "versionCode"])
if not re.fullmatch(r"\d+\.\d+\.\d+", NAME) or CODE < 1:
    raise ValueError("Invalid release version")
app = (MAIN / "java/dev/spike/codex/AppVersion.java").read_text()
if f'static final String NAME = "{NAME}";' not in app:
    raise ValueError("AppVersion must match AndroidManifest.xml")

if __name__ == "__main__":
    print(NAME)
