import { readdirSync, readFileSync, statSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const CARGO_RESULT = /^test result: (\w+)\. (\d+) passed; (\d+) failed; (\d+) ignored; (\d+) measured; (\d+) filtered out/

export function cargoTotals(log) {
  const totals = { suites: 0, passed: 0, failed: 0, ignored: 0, filtered: 0, notOk: 0 }
  for (const line of log.split('\n')) {
    const match = line.trim().match(CARGO_RESULT)
    if (!match) continue
    totals.suites += 1
    totals.passed += Number(match[2])
    totals.failed += Number(match[3])
    totals.ignored += Number(match[4])
    totals.filtered += Number(match[6])
    if (match[1] !== 'ok') totals.notOk += 1
  }
  return totals
}

const attribute = (tag, name) => {
  const match = tag.match(new RegExp(`\\s${name}="(\\d+)"`))
  return match ? Number(match[1]) : 0
}

export function junitTotals(documents) {
  const totals = { files: 0, tests: 0, skipped: 0, failures: 0, errors: 0 }
  for (const document of documents) {
    const tags = document.match(/<testsuite\s[^>]*>/g) ?? []
    if (tags.length === 0) throw new Error('A JUnit report has no testsuite element.')
    totals.files += 1
    for (const tag of tags) {
      totals.tests += attribute(tag, 'tests')
      totals.skipped += attribute(tag, 'skipped')
      totals.failures += attribute(tag, 'failures')
      totals.errors += attribute(tag, 'errors')
    }
  }
  return totals
}

export function junitFailures(document) {
  return [...document.matchAll(/<testcase\s([^>]*[^/>])>\s*<(?:failure|error)\b[^>]*>([^<\n]*)/g)].map(([, tag, message]) => {
    const value = (name) => tag.match(new RegExp(`(?:^|\\s)${name}="([^"]*)"`))?.[1] ?? 'unknown'
    return `${value('classname')}.${value('name')}: ${message.trim()}`
  })
}

export function cargoProblems(totals) {
  const problems = []
  if (totals.suites === 0) problems.push('The cargo log has no test result lines.')
  if (totals.passed === 0) problems.push('cargo ran no passing tests.')
  if (totals.failed > 0 || totals.notOk > 0) problems.push(`cargo reported ${totals.failed} failed tests.`)
  if (totals.ignored > 0) problems.push(`cargo skipped ${totals.ignored} ignored tests.`)
  if (totals.filtered > 0) problems.push(`cargo filtered out ${totals.filtered} tests.`)
  return problems
}

export function junitProblems(totals) {
  const problems = []
  if (totals.files === 0) problems.push('No JUnit reports were found.')
  if (totals.tests === 0) problems.push('The JUnit reports hold no tests.')
  if (totals.failures > 0 || totals.errors > 0) {
    problems.push(`The JUnit reports have ${totals.failures} failures and ${totals.errors} errors.`)
  }
  if (totals.skipped > 0) problems.push(`The JUnit reports have ${totals.skipped} skipped tests.`)
  return problems
}

export function nodeTotals(log) {
  const totals = { summaries: 0, tests: 0, pass: 0, fail: 0, cancelled: 0, skipped: 0, todo: 0 }
  for (const line of log.split('\n')) {
    const match = line.trim().match(/^(?:ℹ|#) (tests|pass|fail|cancelled|skipped|todo) (\d+)$/)
    if (!match) continue
    if (match[1] === 'tests') totals.summaries += 1
    totals[match[1]] += Number(match[2])
  }
  return totals
}

export function nodeProblems(totals) {
  const problems = []
  if (totals.summaries === 0) problems.push('The node test log has no summary.')
  if (totals.pass === 0) problems.push('node ran no passing tests.')
  if (totals.fail > 0 || totals.cancelled > 0) problems.push(`node reported ${totals.fail} failed and ${totals.cancelled} cancelled tests.`)
  if (totals.skipped > 0 || totals.todo > 0) problems.push(`node skipped ${totals.skipped} tests and left ${totals.todo} as todo.`)
  return problems
}

function reportFiles(directory) {
  if (!statSync(directory, { throwIfNoEntry: false })?.isDirectory()) {
    throw new Error(`${directory} is not a folder.`)
  }
  return readdirSync(directory, { recursive: true })
    .map((name) => path.join(directory, name))
    .filter((file) => path.basename(file).startsWith('TEST-') && file.endsWith('.xml'))
}

function main(argv) {
  const cargoLogs = []
  const junitDirectories = []
  const nodeLogs = []
  for (let index = 0; index < argv.length; index += 2) {
    const [flag, value] = [argv[index], argv[index + 1]]
    if (value === undefined) throw new Error(`${flag} needs a value.`)
    if (flag === '--cargo') cargoLogs.push(value)
    else if (flag === '--junit') junitDirectories.push(value)
    else if (flag === '--node') nodeLogs.push(value)
    else throw new Error(`Unknown argument ${flag}.`)
  }
  if (cargoLogs.length === 0 && junitDirectories.length === 0 && nodeLogs.length === 0) {
    throw new Error('usage: check-test-results.mjs [--cargo <log>]... [--junit <folder>]... [--node <log>]...')
  }
  const problems = []
  for (const log of cargoLogs) {
    const totals = cargoTotals(readFileSync(log, 'utf8'))
    console.log(`${log}: ${totals.passed} passed, ${totals.failed} failed, ${totals.ignored} ignored in ${totals.suites} suites`)
    problems.push(...cargoProblems(totals).map((problem) => `${log}: ${problem}`))
  }
  for (const directory of junitDirectories) {
    const documents = reportFiles(directory).map((file) => readFileSync(file, 'utf8'))
    const totals = junitTotals(documents)
    console.log(`${directory}: ${totals.tests} tests, ${totals.failures} failures, ${totals.errors} errors, ${totals.skipped} skipped in ${totals.files} reports`)
    problems.push(...junitProblems(totals).map((problem) => `${directory}: ${problem}`), ...documents.flatMap(junitFailures))
  }
  for (const log of nodeLogs) {
    const totals = nodeTotals(readFileSync(log, 'utf8'))
    console.log(`${log}: ${totals.pass} passed, ${totals.fail} failed, ${totals.skipped} skipped, ${totals.todo} todo`)
    problems.push(...nodeProblems(totals).map((problem) => `${log}: ${problem}`))
  }
  for (const problem of problems) console.error(problem)
  return problems.length === 0 ? 0 : 1
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  try {
    process.exitCode = main(process.argv.slice(2))
  } catch (error) {
    console.error(error.message)
    process.exitCode = 2
  }
}
