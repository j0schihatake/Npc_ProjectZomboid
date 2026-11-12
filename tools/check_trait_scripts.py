"""Reject unbalanced PZ script blocks before they can stall ScriptParser."""
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[1]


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


def main():
    for sample in ('module Test { trait One {}', 'module Test {} }'):
        try:
            validate(sample)
        except ValueError:
            continue
        raise AssertionError('Malformed script accepted')
    validate('module Test { trait One { Text = "}", } /* { */ // }\n }')
    paths = sorted((ROOT / '42/media/scripts').rglob('*.txt'))
    for path in paths:
        lines = path.read_text(encoding='utf-8-sig').splitlines()
        if len(lines) < 2 or not lines[-1].lstrip().startswith('//'):
            raise SystemExit(f'{path.relative_to(ROOT)}: require a terminal comment after module closure')
        try:
            validate('\n'.join(lines))
        except ValueError as error:
            raise SystemExit(f'{path.relative_to(ROOT)}: {error}') from error
    print(f'PZ script block checks passed: {len(paths)} files; missing/extra brace regression covered.')


if __name__ == '__main__':
    main()
