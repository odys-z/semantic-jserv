"""
Keep the CI's deploy config (tasks.ci.json) at the versions of the release's (jserv-album/tasks.0.8.0.json).

    python sync_versions.py [--check] [<release config> [<ci config>]]

Without --check, the versions of FIELDS are copied from the release config into the CI config, and its
package_dir set to build-<version>; only those lines are rewritten, the file's layout and comments are kept.
A field missing in the CI config is added after the one before it in FIELDS.

With --check (synode-package.yml), nothing is written: prints a table (also into $GITHUB_STEP_SUMMARY), and
exits 1 if any differs; run this script without --check, and commit tasks.ci.json.

The configs default to this repository's, relative to this script: ../../jserv-album/tasks.0.8.0.json and
tasks.ci.json beside it. Change RELEASE when the release's config is another file, e.g. tasks.0.9.0.json.
"""
import json
import os
import re
import sys

RELEASE = os.path.join('jserv-album', 'tasks.0.8.0.json')

# the versions of the release; the CI's other fields (jre, build_android, deploy, ...) are its own
FIELDS = ['version', 'ver_synodepy3', 'apk_ver', 'html_jar_v', 'web_ver', 'desktop_ver', 'ipcagent_ver',
          'upportal_ver']


def expected(release: dict) -> dict:
    vers = {f: release[f] for f in FIELDS if f in release}
    vers['package_dir'] = f'build-{release["version"]}'
    return vers


def field_line(field: str) -> re.Pattern:
    # "field" : "value",  of one line, as tasks.ci.json is written
    return re.compile(r'^(\s*"' + re.escape(field) + r'"\s*:\s*)"([^"]*)"', re.M)


def sync(text: str, vers: dict, nl: str = '\n') -> str:
    for f, v in vers.items():
        p = field_line(f)
        if p.search(text):
            text = p.sub(lambda m: f'{m.group(1)}"{v}"', text, count=1)
            continue
        # missing: after the line of the field before it, with the same indent and alignment
        before = FIELDS[:FIELDS.index(f)] if f in FIELDS else []
        prev = next((b for b in reversed(before) if field_line(b).search(text)), None)
        if prev is None:
            raise ValueError(f'{f}: missing, and no field before it to add it after')
        m = re.search(r'^(\s*)"' + re.escape(prev) + r'"(\s*):(\s*)"[^"]*",?[^\n]*\n', text, re.M)
        indent, gap = m.group(1), ' ' * max(1, len(prev) + len(m.group(2)) - len(f))
        at = m.end()
        # and after its comment, "//<field>", if any
        c = re.compile(r'[ \t]*"//' + re.escape(prev) + r'"[^\n]*\n').match(text, at)
        if c:
            at = c.end()
        text = text[:at] + f'{indent}"{f}"{gap}: "{v}",{nl}' + text[at:]
    return text


def main():
    args = [a for a in sys.argv[1:] if a != '--check']
    check = '--check' in sys.argv[1:]
    root = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..')
    release = args[0] if len(args) > 0 else os.path.join(root, RELEASE)
    ci = args[1] if len(args) > 1 else os.path.join(os.path.dirname(os.path.abspath(__file__)), 'tasks.ci.json')

    with open(release, encoding='utf-8') as f:
        vers = expected(json.load(f))
    with open(ci, encoding='utf-8', newline='') as f:   # its line endings kept
        text = f.read()
    cur = json.loads(text)

    rows = [f'| {k} | {cur.get(k)} | {v} | {"ok" if cur.get(k) == v else "**differs**"} |' for k, v in vers.items()]
    diffs = [k for k, v in vers.items() if cur.get(k) != v]

    if check:
        lines = [f'### {os.path.basename(ci)} against {os.path.basename(release)}',
                 '| field | ci | release | |', '|---|---|---|---|', *rows]
        print('\n'.join(lines))
        summary = os.environ.get('GITHUB_STEP_SUMMARY')
        if summary:
            with open(summary, 'a', encoding='utf-8') as f:
                f.write('\n'.join(lines) + '\n')
        for k in diffs:
            print(f'::error::{k} is {cur.get(k)} in {os.path.basename(ci)}, but {vers[k]} in '
                  f'{os.path.basename(release)}: run .github/package/sync_versions.py and commit {os.path.basename(ci)}')
        sys.exit(1 if diffs else 0)

    if not diffs:
        print(f'{os.path.basename(ci)}: the versions of {os.path.basename(release)} already')
        return
    text = sync(text, vers, '\r\n' if '\r\n' in text else '\n')
    synced = json.loads(text)              # still json, and every field as expected
    assert all(synced.get(k) == v for k, v in vers.items()), 'not synchronized'
    with open(ci, 'w', encoding='utf-8', newline='') as f:
        f.write(text)
    for k in diffs:
        print(f'{k}: {cur.get(k)} -> {vers[k]}')


if __name__ == '__main__':
    main()
