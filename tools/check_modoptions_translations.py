"""Keep B42 ModOptions texts safe for getText(...).formatted() without Lua deps."""
from pathlib import Path
import json
import re

root = Path(__file__).resolve().parents[1]
translations = root / 'common/media/lua/shared/Translate'
en = json.loads((translations / 'EN/UI.json').read_text())
ru = json.loads((translations / 'RU/UI.json').read_text())
settings = (root / 'common/media/lua/client/PersonalKnox/Settings.lua').read_text()
keys = set(re.findall(r'"(UI_PersonalKnox_[^"]+)"', settings))

missing = (keys - set(en)) | (keys - set(ru))
assert not missing, f'Missing ModOptions translation keys: {sorted(missing)}'
assert all(re.search('[А-Яа-яЁё]', ru[key]) for key in keys), 'ModOptions require Russian text'
# B42 calls getText() with no format arguments for these values.  Its legacy
# translation fixer changes a literal percent into an invalid formatter token.
unsafe = [key for key in keys if '%' in en[key] or '%' in ru[key]]
assert not unsafe, f'Unsafe percent token in ModOptions text: {unsafe}'
print(f'ModOptions translation safety passed: {len(keys)} labels, tooltips and choices.')
