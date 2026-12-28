"""Recreate the supplemental input tree without changing the source checkouts."""
from pathlib import Path
import argparse
import hashlib
import json
import os
import posixpath
import shutil
import tempfile

HERE = Path(__file__).resolve().parent
REVISION = '3d12d70d765934c2f59d1d1d3eb4485719c04361'
STABLE = 'specification/network/resource-manager/Microsoft.Network/stable'
AZURE = f'https://raw.githubusercontent.com/Azure/azure-rest-api-specs/{REVISION}/{STABLE}/'
POLICIES = 'https://developer.spotify.com/reference/policies.yaml'


def load(name):
    return json.loads((HERE / name).read_bytes())


def confined(root, name):
    path = (root / name).resolve()
    if not path.is_relative_to(root.resolve()):
        raise ValueError(f'Outside {root}: {name}')
    return path


def sources():
    """Yield entry path, destination relative to output, source URL or None, and SHA-256."""
    entries = load('entries.json')
    deps = load('dependencies.json')
    expected = load('expected-files.json')
    if set(entries) != set(expected):
        raise ValueError('Entry lists differ')
    for api, checksum in entries.items():
        yield api, api, None, checksum
        parent = Path(api).parent
        for filename in expected[api]:
            if api == 'APIs/spotify.com/1.0.0/openapi.yaml' and filename == '../policies.yaml':
                url = POLICIES
            else:
                url = AZURE + parent.name + '/' + filename
            yield api, posixpath.normpath((parent / filename).as_posix()), url, deps[url]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('directory', type=Path, help='APIs.guru snapshot root')
    parser.add_argument('azure', type=Path, help='Microsoft azure-rest-api-specs checkout root')
    parser.add_argument('policies', type=Path, help='Spotify policies.yaml matching the recorded hash')
    parser.add_argument('output', type=Path, help='A new directory to create')
    args = parser.parse_args()
    if args.output.exists() or args.output.is_symlink():
        parser.error(f'Output already exists: {args.output}')
    args.output.parent.mkdir(parents=True, exist_ok=True)
    # A missing or changed source must not leave a partial survey ready to run.
    with tempfile.TemporaryDirectory(dir=args.output.parent) as tmp:
        staged = Path(tmp) / 'inputs'
        staged.mkdir()
        count, dependencies = restore(args, staged)
        staged.rename(args.output)
    print(f'Verified and staged {count} definitions and {dependencies} distinct dependencies.')


def restore(args, staged):
    cached = {}
    count = 0
    for api, dest, url, checksum in sources():
        target = confined(staged, dest)
        target.parent.mkdir(parents=True, exist_ok=True)
        if url is not None and url in cached:
            try:
                os.link(cached[url], target)
            except OSError:
                shutil.copyfile(cached[url], target)
            continue
        if url is None:
            src = confined(args.directory, api)
            count += 1
        elif url == POLICIES:
            src = args.policies
        else:
            src = confined(args.azure / STABLE, url.removeprefix(AZURE))
        content = src.read_bytes()
        if hashlib.sha256(content).hexdigest() != checksum:
            raise ValueError(f'Content changed: {src}')
        with target.open('xb') as f:
            f.write(content)
        if url is not None:
            cached[url] = target
    return count, len(cached)


if __name__ == '__main__':
    main()
