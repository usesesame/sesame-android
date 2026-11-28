import assert from 'node:assert/strict'
import { spawnSync } from 'node:child_process'
import { mkdtempSync } from 'node:fs'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { test } from 'node:test'

const script = path.join(import.meta.dirname, 'check-native-paths.sh')

function apk(entries) {
  const file = path.join(mkdtempSync(path.join(tmpdir(), 'sesame-native-paths-')), 'fictional.apk')
  const writer = 'import sys, zipfile, json\nwith zipfile.ZipFile(sys.argv[1], "w") as z:\n    for name, text in json.loads(sys.argv[2]).items():\n        z.writestr(name, text)\n'
  const made = spawnSync('python3', ['-I', '-c', writer, file, JSON.stringify(entries)])
  assert.equal(made.status, 0, String(made.stderr))
  return file
}

const run = (file) => spawnSync('bash', [script, file], { encoding: 'utf8' })

test('a library with no build machine paths in both ABIs passes', () => {
  const result = run(apk({
    'lib/arm64-v8a/libsesame_mobile.so': 'fictional /cargo/registry/src/x.rs /rustc/abc/library/core.rs',
    'lib/x86_64/libsesame_mobile.so': 'fictional /sesame-android/rust/src/lib.rs',
    'lib/x86_64/libother.so': 'fictional /home/someone/elsewhere.c',
  }))
  assert.equal(result.status, 0, result.stdout + result.stderr)
})

test('a home folder or temporary path in the library fails', () => {
  for (const leaked of ['/home/fictional-user/.cargo/registry/x.rs', '/Users/fictional/x.rs', '/tmp/build/x.rs', 'C:\\Users\\fictional\\x.rs']) {
    const result = run(apk({
      'lib/arm64-v8a/libsesame_mobile.so': `before ${leaked} after`,
      'lib/x86_64/libsesame_mobile.so': 'clean',
    }))
    assert.equal(result.status, 1, leaked)
    assert.match(result.stdout, /holds build machine paths/)
  }
})

test('a missing ABI or a file that is not an APK fails', () => {
  const oneAbi = run(apk({ 'lib/arm64-v8a/libsesame_mobile.so': 'clean' }))
  assert.equal(oneAbi.status, 1)
  assert.match(oneAbi.stdout, /no lib\/x86_64\/libsesame_mobile.so/)
  assert.equal(run(path.join(tmpdir(), 'sesame-no-such-fictional.apk')).status, 1)
  assert.equal(spawnSync('bash', [script], { encoding: 'utf8' }).status, 2)
})
