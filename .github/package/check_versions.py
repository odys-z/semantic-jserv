"""
Check the versions pinned in a deploy config (tasks.ci.json) against their sources' versions.

    python check_versions.py <tasks.ci.json> <sources folder> [source-versions.json]

source-versions.json (default: beside this script) maps a field of the deploy config to the file
holding its source's version, relative to the sources folder:
    pom.xml         <project><version>
    package.json    "version"
    pyproject.toml  [project] version
Prints a table (also into $GITHUB_STEP_SUMMARY), and exits 1 if any version differs or is not found.
"""
import json
import os
import re
import sys
import xml.etree.ElementTree as ET


def source_version(path: str) -> str:
    name = os.path.basename(path)
    if name == 'pom.xml':
        root = ET.parse(path).getroot()
        ns = root.tag[:root.tag.index('}') + 1] if root.tag.startswith('{') else ''
        v = root.find(f'{ns}version')       # the project's own, not <parent>'s
        if v is None or not (v.text or '').strip():
            raise ValueError('no <project><version>')
        return v.text.strip()
    if name == 'package.json':
        with open(path, encoding='utf-8') as f:
            return json.load(f)['version']
    if name == 'pyproject.toml':
        with open(path, encoding='utf-8') as f:
            m = re.search(r'^\[project\][^\[]*?^version\s*=\s*"([^"]+)"', f.read(), re.M | re.S)
        if m is None:
            raise ValueError('no [project] version')
        return m.group(1)
    raise ValueError(f'unknown kind of version file: {name}')


def main():
    if len(sys.argv) < 3:
        sys.exit(__doc__)
    deploy, src = sys.argv[1], sys.argv[2]
    table = sys.argv[3] if len(sys.argv) > 3 else os.path.join(os.path.dirname(os.path.abspath(__file__)),
                                                               'source-versions.json')
    with open(deploy, encoding='utf-8') as f:
        pins = json.load(f)
    with open(table, encoding='utf-8') as f:
        checks = {k: v for k, v in json.load(f).items() if not k.startswith('//')}

    rows, errs = [], []
    for field, rel in checks.items():
        pinned = pins.get(field)
        try:
            ver = source_version(os.path.join(src, rel))
        except (OSError, ValueError, KeyError) as e:
            ver = None
            errs.append(f'{field}: cannot read the version of {rel}: {e}')
        ok = ver is not None and pinned == ver
        if ver is not None and not ok:
            errs.append(f'{field} is {pinned} in {os.path.basename(deploy)}, but {rel} is {ver}')
        rows.append(f'| {field} | {pinned} | {rel} | {ver} | {"ok" if ok else "**differs**"} |')

    lines = ['### Pinned versions against the sources', '| field | pinned | source | version | |',
             '|---|---|---|---|---|', *rows]
    print('\n'.join(lines))
    summary = os.environ.get('GITHUB_STEP_SUMMARY')
    if summary:
        with open(summary, 'a', encoding='utf-8') as f:
            f.write('\n'.join(lines) + '\n')
    for e in errs:
        print(f'::error::{e}')
    sys.exit(1 if errs else 0)


if __name__ == '__main__':
    main()
