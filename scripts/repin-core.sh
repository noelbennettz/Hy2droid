#!/usr/bin/env bash
#
# Move the pinned Hysteria core to another upstream release and carry the new
# version through the files that repeat it.
#
#   scripts/repin-core.sh [tag|latest]     (default: latest)
#
# `scripts/core.sh upgrade` downloads all four ABIs, checks each against
# upstream `hashes.txt` and rewrites `core/core.properties`. This script then
# updates the README core badge, `NOTICE` and the bug-report placeholder, and
# runs the checks that guard those files.
#
# The change is left uncommitted on the current branch. The manually dispatched
# `.github/workflows/repin-core.yml` runs this script and opens the pull request.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

want="${1:-latest}"
if [ "$want" = "latest" ]; then
  tag="$(bash scripts/core.sh latest)"
elif [ "${want#app/}" != "$want" ]; then
  tag="$want"
elif [ "${want#v}" != "$want" ]; then
  tag="app/$want"
else
  tag="app/v$want"
fi
version="${tag#app/}"
if ! [[ "$version" =~ ^v[0-9]+\.[0-9]+\.[0-9]+$ ]]; then
  echo "repin-core: expected a release tag like app/vX.Y.Z or latest, got '$want'" >&2
  exit 2
fi

current="$(sed -n 's/^HYSTERIA_VERSION=//p' core/core.properties | head -n1)"
if [ "$current" = "$version" ]; then
  echo "core is already pinned to $version"
  exit 0
fi

bash scripts/core.sh upgrade "$tag"

python3 - "$version" <<'PY'
import re
import sys

version = sys.argv[1]
plain = version[1:] if version.startswith('v') else version
problems = []


def rewrite(path, pattern, replacement):
    text = open(path, encoding='utf-8').read()
    updated, count = re.subn(pattern, replacement, text, flags=re.M)
    if count != 1:
        problems.append(f'{path}: expected one match for {pattern!r}, found {count}')
        return
    with open(path, 'w', encoding='utf-8') as out:
        out.write(updated)
    print(f'updated {path}')


rewrite(
    'README.md',
    r'Hysteria%20core-[0-9]+\.[0-9]+\.[0-9]+-blue',
    f'Hysteria%20core-{plain}-blue',
)
rewrite(
    'NOTICE',
    r'^(The bundled Hysteria 2 core \(libhysteria\.so, version )v[0-9]+\.[0-9]+\.[0-9]+(\) is built from)$',
    rf'\g<1>{version}\g<2>',
)
rewrite(
    '.github/ISSUE_TEMPLATE/bug_report.yml',
    r'^(      placeholder: .*, core )v[0-9]+\.[0-9]+\.[0-9]+$',
    rf'\g<1>{version}',
)

if problems:
    for problem in problems:
        print(f'repin-core: {problem}', file=sys.stderr)
    print('repin-core: core/core.properties moved but the version mentions did not; fix them by hand', file=sys.stderr)
    sys.exit(1)
PY

bash scripts/core.sh verify
bash scripts/check-native-licences.sh
bash scripts/check-version-consistency.sh --local
bash scripts/check-docs.sh
bash scripts/check-style.sh

echo "repin-core: $current -> $version ready for review"
echo "  git diff core/core.properties NOTICE README.md .github/ISSUE_TEMPLATE/bug_report.yml"
