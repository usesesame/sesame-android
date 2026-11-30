import { readFileSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

export function releaseNotes(changelog, version) {
  const lines = changelog.split('\n')
  const start = lines.findIndex((line) => line.trim() === `## ${version}`)
  if (start < 0) throw new Error(`CHANGELOG.md has no section for ${version}.`)
  const rest = lines.slice(start + 1)
  const end = rest.findIndex((line) => /^## /.test(line))
  const notes = (end < 0 ? rest : rest.slice(0, end)).join('\n').trim()
  if (notes === '') throw new Error(`The CHANGELOG.md section for ${version} is empty.`)
  return `${notes}\n`
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  try {
    const version = process.argv[2]
    if (!version || process.argv.length !== 3) throw new Error('usage: release-notes.mjs <version>')
    const changelog = readFileSync(path.join(import.meta.dirname, '..', 'CHANGELOG.md'), 'utf8')
    process.stdout.write(releaseNotes(changelog, version))
  } catch (error) {
    console.error(error.message)
    process.exitCode = 1
  }
}
