"""Android JSON escapes '/' as '\\/', which is invalid in TOML basic strings."""
from pathlib import Path
import re

root = Path(__file__).resolve().parents[1]
# No production writer needs JSON string quoting. Scan indirect helpers too.
# Ignore comments, strings and chars, but preserve token boundaries.
literals = re.compile(r"""//[^\n]*|/\*.*?\*/|"(?:\\.|[^"\\])*"|'(?:\\.|[^'\\])*'""", re.S)
forbidden = re.compile(r'\bJSONObject\s*(?:\.\s*(?:quote\b|\*)|::\s*quote\b)')
for folder in ('app', 'native', 'tools', 'tests'):
    for source in (root / folder).rglob('*'):
        if source.suffix not in {'.java', '.kt', '.kts'}:
            continue
        code = literals.sub(' ', source.read_text(encoding='utf-8'))
        if source == root / 'tests/OfflineToolCall101.java':
            # This fixture quotes one command as JavaScript for the loopback tool.
            code = code.replace('JSONObject.quote(command)', '', 1)
        if forbidden.search(code):
            raise SystemExit(f'{source.relative_to(root)}: use Registry.quote for TOML fields')
print('PASS TOML quoting guard')
