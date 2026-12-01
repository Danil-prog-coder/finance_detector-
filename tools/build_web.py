"""Собирает сайт docs/index.html из moi_dengi.html.

Тот же код, что и на claude.ai, плюс два скрипта облака (config.js, fb.js).
Запуск из корня репозитория:  python tools/build_web.py
"""
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
SRC = ROOT / 'moi_dengi.html'
OUT = ROOT / 'docs' / 'index.html'

ANCHOR = '<meta name="viewport"'
INJECT = (
    '<meta name="theme-color" content="#e4d6f1">\n'
    '<script src="config.js"></script>\n'
    '<script src="fb.js"></script>\n'
)


def main() -> None:
    html = SRC.read_text(encoding='utf-8')
    i = html.find(ANCHOR)
    if i < 0:
        raise SystemExit('В moi_dengi.html не найден <meta name="viewport">')
    j = html.index('>', i) + 1
    html = html[:j] + '\n' + INJECT + html[j:].lstrip('\n')
    OUT.write_text(html, encoding='utf-8', newline='\n')
    print(f'{OUT.relative_to(ROOT)}: {len(html.encode("utf-8"))} байт')


if __name__ == '__main__':
    main()
