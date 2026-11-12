"""Reject unbalanced PZ script blocks before they can stall ScriptParser."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]
KEE_SAVE_COMPAT_TRAITS = {
    'kee:companions_1', 'kee:companions_2', 'kee:companions_3',
    'kee:companions_4', 'kee:nosy_neighbor', 'kee:town_local',
}


def validate(text):
    # Strings/comments may contain braces; retain newlines for diagnostics.
    tokens = re.compile(r'"(?:\\.|[^"\\])*"|//[^\n]*|/\*[\s\S]*?\*/|[{}]')
    opened = []
    for token in tokens.finditer(text):
        line = text.count('\n', 0, token.start()) + 1
        if token.group() == '{':
            opened.append(line)
        elif token.group() == '}':
            if not opened:
                raise ValueError(f'unexpected closing brace at line {line}')
            opened.pop()
    if opened:
        raise ValueError(f'unclosed block at line {opened[-1]}')


def trait_definition_ids(text):
    # B42 resolves the CharacterTrait field through the CHARACTER_TRAIT registry;
    # the type must be registered in media/registries.lua (ModRegistries.init),
    # otherwise script load and player save load crash with NPE.
    block = re.compile(r'character_trait_definition\s+(\S+)\s*\{(.*?)\}', re.DOTALL)
    ids = []
    for match in block.finditer(text):
        field = re.search(r'CharacterTrait\s*=\s*([^,\n]+)', match.group(2))
        ids.append(field.group(1).strip() if field else None)
    return ids


def require_registered_traits(ids, label):
    registry = ROOT / 'common/media/registries.lua'
    if not registry.is_file():
        raise SystemExit(f'{label}: common/media/registries.lua is missing')
    registered = set()
    for line in registry.read_text(encoding='utf-8').splitlines():
        match = re.match(r'\s*CharacterTrait\.register\("([^"]+)"\)', line)
        if match:
            registered.add(match.group(1).strip().lower())
    for index, trait_id in enumerate(ids, 1):
        if not trait_id or trait_id.lower() not in registered:
            raise SystemExit(
                f'{label}: character_trait_definition #{index} uses CharacterTrait={trait_id} '
                'not registered in common/media/registries.lua'
            )
    return len(registered)


def main():
    for sample in ('module Test { trait One {}', 'module Test {} }'):
        try:
            validate(sample)
        except ValueError:
            continue
        raise AssertionError('Malformed script accepted')
    validate('module Test { trait One { Text = "}", } /* { */ // }\n }')
    sample_ids = trait_definition_ids(
        'module Test { character_trait_definition a:b { CharacterTrait = a:b, } }\n// end'
    )
    if sample_ids != ['a:b']:
        raise AssertionError('Trait definition parser failed')
    paths = sorted((ROOT / '42/media/scripts').rglob('*.txt'))
    registry = ROOT / 'common/media/registries.lua'
    registered = {
        match.group(1).strip().lower()
        for match in re.finditer(r'CharacterTrait\.register\("([^"]+)"\)', registry.read_text(encoding='utf-8'))
    }
    missing_compat = KEE_SAVE_COMPAT_TRAITS - registered
    if missing_compat:
        raise SystemExit('missing KEE save-compat registry ids: ' + ', '.join(sorted(missing_compat)))
    for path in paths:
        lines = path.read_text(encoding='utf-8-sig').splitlines()
        if len(lines) < 2 or not lines[-1].lstrip().startswith('//'):
            raise SystemExit(f'{path.relative_to(ROOT)}: require a terminal comment after module closure')
        try:
            validate('\n'.join(lines))
            trait_ids = trait_definition_ids('\n'.join(lines))
        except ValueError as error:
            raise SystemExit(f'{path.relative_to(ROOT)}: {error}') from error
        require_registered_traits(trait_ids, path.relative_to(ROOT))
    print(f'PZ script block checks passed: {len(paths)} files; missing/extra brace regression covered; '
          'trait CharacterTrait ids verified against common/media/registries.lua.')


if __name__ == '__main__':
    main()
