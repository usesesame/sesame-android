import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { mkdirSync, mkdtempSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { test } from 'node:test'

import { cargoProblems, cargoTotals, junitProblems, junitTotals, nodeProblems, nodeTotals } from './check-test-results.mjs'

const script = path.join(import.meta.dirname, 'check-test-results.mjs')
const okLine = (passed, ignored = 0) =>
  `test result: ok. ${passed} passed; 0 failed; ${ignored} ignored; 0 measured; 0 filtered out; finished in 0.01s`
const suite = (tests, skipped = 0, failures = 0, errors = 0) =>
  `<?xml version="1.0" encoding="UTF-8"?>\n<testsuite name="Fictional" tests="${tests}" skipped="${skipped}" failures="${failures}" errors="${errors}" timestamp="2026-11-28T00:00:00" time="0.1">\n</testsuite>\n`

function run(args) {
  try {
    return { status: 0, output: execFileSync(process.execPath, [script, ...args], { encoding: 'utf8', stdio: 'pipe' }) }
  } catch (error) {
    return { status: error.status, output: `${error.stdout}${error.stderr}` }
  }
}

function folder(files) {
  const root = mkdtempSync(path.join(tmpdir(), 'sesame-test-results-'))
  for (const [name, text] of Object.entries(files)) {
    mkdirSync(path.dirname(path.join(root, name)), { recursive: true })
    writeFileSync(path.join(root, name), text)
  }
  return root
}

test('a clean cargo log adds every suite and has no problems', () => {
  const totals = cargoTotals(['running 3 tests', okLine(3), 'running 0 tests', okLine(0), `   ${okLine(5)}`].join('\n'))
  assert.deepEqual(totals, { suites: 3, passed: 8, failed: 0, ignored: 0, filtered: 0, notOk: 0 })
  assert.deepEqual(cargoProblems(totals), [])
})

test('an ignored cargo test is a problem', () => {
  assert.match(cargoProblems(cargoTotals(okLine(4, 2))).join(), /skipped 2 ignored/)
})

test('a failed or filtered cargo run is a problem', () => {
  const failed = 'test result: FAILED. 3 passed; 1 failed; 0 ignored; 0 measured; 0 filtered out; finished in 0.01s'
  assert.match(cargoProblems(cargoTotals(failed)).join(), /1 failed/)
  const filtered = 'test result: ok. 3 passed; 0 failed; 0 ignored; 0 measured; 7 filtered out; finished in 0.01s'
  assert.match(cargoProblems(cargoTotals(filtered)).join(), /filtered out 7/)
})

test('a cargo log with no results or no passing tests is a problem', () => {
  assert.match(cargoProblems(cargoTotals('error: could not compile')).join(), /no test result lines/)
  assert.match(cargoProblems(cargoTotals(okLine(0))).join(), /no passing tests/)
})

test('JUnit reports add up and a skipped test is a problem', () => {
  const clean = junitTotals([suite(4), suite(6)])
  assert.deepEqual(clean, { files: 2, tests: 10, skipped: 0, failures: 0, errors: 0 })
  assert.deepEqual(junitProblems(clean), [])
  assert.match(junitProblems(junitTotals([suite(4, 1)])).join(), /1 skipped/)
  assert.match(junitProblems(junitTotals([suite(4, 0, 1, 2)])).join(), /1 failures and 2 errors/)
})

test('the command names each failed device test', () => {
  const report = `<testsuite name="Fictional" tests="3" skipped="0" failures="1" errors="1">
<testcase name="opens" classname="app.example.PageTest" time="0.1"/>
<testcase name="scrolls" classname="app.example.PageTest" time="0.1">
<failure>java.lang.AssertionError: no scroll region
\tat app.example.PageTest.scrolls(PageTest.kt:12)</failure>
</testcase>
<testcase name="closes" classname="app.example.PageTest" time="0.1"><error type="x">Process crashed.</error></testcase>
</testsuite>`
  const result = run(['--junit', folder({ 'TEST-One.xml': report })])
  assert.equal(result.status, 1)
  assert.match(result.output, /^app\.example\.PageTest\.scrolls: java\.lang\.AssertionError: no scroll region$/m)
  assert.match(result.output, /^app\.example\.PageTest\.closes: Process crashed\.$/m)
  assert.doesNotMatch(result.output, /PageTest\.opens/)
})

test('no JUnit reports, no tests or a report without a suite is a problem', () => {
  assert.match(junitProblems(junitTotals([])).join(), /No JUnit reports/)
  assert.match(junitProblems(junitTotals([suite(0)])).join(), /hold no tests/)
  assert.throws(() => junitTotals(['<testcase name="x"/>']), /no testsuite element/)
})

test('the command passes clean results and fails on a skip', () => {
  const clean = folder({ 'cargo.log': okLine(5), 'reports/a/TEST-One.xml': suite(3), 'reports/b/TEST-Two.xml': suite(2) })
  const passing = run(['--cargo', path.join(clean, 'cargo.log'), '--junit', path.join(clean, 'reports')])
  assert.equal(passing.status, 0, passing.output)
  assert.match(passing.output, /5 tests, 0 failures, 0 errors, 0 skipped in 2 reports/)

  const skipped = folder({ 'reports/TEST-One.xml': suite(3, 1) })
  assert.equal(run(['--junit', path.join(skipped, 'reports')]).status, 1)
  const ignored = folder({ 'cargo.log': okLine(5, 1) })
  assert.equal(run(['--cargo', path.join(ignored, 'cargo.log')]).status, 1)
})

test('the command refuses a missing folder, no arguments and unknown flags', () => {
  assert.equal(run(['--junit', path.join(tmpdir(), 'sesame-no-such-folder-fictional')]).status, 2)
  assert.equal(run([]).status, 2)
  assert.equal(run(['--other', 'x']).status, 2)
  assert.equal(run(['--cargo']).status, 2)
})

const nodeSummary = ({ pass = 3, fail = 0, skipped = 0, todo = 0, cancelled = 0 } = {}, mark = 'ℹ') =>
  [`${mark} tests ${pass + fail + skipped + todo}`, `${mark} suites 0`, `${mark} pass ${pass}`, `${mark} fail ${fail}`, `${mark} cancelled ${cancelled}`, `${mark} skipped ${skipped}`, `${mark} todo ${todo}`].join('\n')

test('a clean node test log in spec or tap form has no problems', () => {
  assert.deepEqual(nodeProblems(nodeTotals(nodeSummary())), [])
  assert.deepEqual(nodeProblems(nodeTotals(nodeSummary({}, '#'))), [])
})

test('a skipped, todo, failed or empty node run is a problem', () => {
  assert.match(nodeProblems(nodeTotals(nodeSummary({ skipped: 1 }))).join(), /skipped 1 tests/)
  assert.match(nodeProblems(nodeTotals(nodeSummary({ todo: 2 }))).join(), /2 as todo/)
  assert.match(nodeProblems(nodeTotals(nodeSummary({ fail: 1 }))).join(), /1 failed/)
  assert.match(nodeProblems(nodeTotals('no summary here')).join(), /no summary/)
  assert.match(nodeProblems(nodeTotals(nodeSummary({ pass: 0 }))).join(), /no passing tests/)
})

test('the command fails a node log with a skip', () => {
  const root = folder({ 'clean.log': nodeSummary(), 'skipped.log': nodeSummary({ skipped: 1 }) })
  assert.equal(run(['--node', path.join(root, 'clean.log')]).status, 0)
  assert.equal(run(['--node', path.join(root, 'skipped.log')]).status, 1)
})
