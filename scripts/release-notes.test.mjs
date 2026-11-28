import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import path from 'node:path'
import { test } from 'node:test'

import { releaseNotes } from './release-notes.mjs'

const changelog = `# Changelog

Intro.

## 0.2.0

- Fictional newer change.

### Before you install

- Fictional note.

## 0.1.0

- Fictional first change.

## 0.0.9
`

test('the section for a version runs to the next version heading and keeps its subheadings', () => {
  assert.equal(releaseNotes(changelog, '0.2.0'), '- Fictional newer change.\n\n### Before you install\n\n- Fictional note.\n')
  assert.equal(releaseNotes(changelog, '0.1.0'), '- Fictional first change.\n')
})

test('a missing or empty section is refused', () => {
  assert.throws(() => releaseNotes(changelog, '0.3.0'), /no section for 0.3.0/)
  assert.throws(() => releaseNotes(changelog, '0.0.9'), /section for 0.0.9 is empty/)
  assert.throws(() => releaseNotes(changelog, '0.1'), /no section for 0.1\b/)
})

test('the repository changelog has notes for the version the app builds', () => {
  const script = path.join(import.meta.dirname, 'release-notes.mjs')
  const build = execFileSync('sed', ['-n', 's/^ *versionName = "\\(.*\\)"$/\\1/p', path.join(import.meta.dirname, '..', 'app', 'build.gradle.kts')], { encoding: 'utf8' }).trim()
  assert.match(build, /^\d+\.\d+\.\d+$/)
  assert.match(execFileSync(process.execPath, [script, build], { encoding: 'utf8' }), /\S/)
})
