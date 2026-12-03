import assert from 'node:assert/strict'
import { execFileSync } from 'node:child_process'
import { mkdtempSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import path from 'node:path'
import { test } from 'node:test'

import { findAdvisories, main, mavenPurl } from './audit-gradle-advisories.mjs'

const modules = [
  { group: 'org.example', name: 'fictional-core', version: '1.0.0' },
  { group: 'org.example', name: 'fictional-ui', version: '1.12.1' },
]
const core = mavenPurl(modules[0])
const ui = mavenPurl(modules[1])

const json = (status, body) => ({ ok: status >= 200 && status < 300, status, json: async () => body })

function fakeOsv(routes) {
  const calls = []
  const fetchImpl = async (url, init = {}) => {
    const body = init.body === undefined ? undefined : JSON.parse(init.body)
    calls.push({ url, body })
    const route = routes[url.replace('https://api.osv.dev/v1', '')]
    if (route === undefined) throw new Error(`unexpected request to ${url}`)
    return typeof route === 'function' ? route(body, calls.length) : route
  }
  return { fetchImpl, calls, wait: async () => {}, delays: [1, 1, 1] }
}

const clean = { '/querybatch': json(200, { results: [{}, {}] }) }

test('modules with no advisories pass and every module is queried once', async () => {
  const osv = fakeOsv(clean)
  const report = await findAdvisories([...modules, modules[0]], osv)
  assert.deepEqual(report, { queried: 2, advisories: [], withdrawn: [] })
  assert.deepEqual(osv.calls[0].body.queries.map((query) => query.package.purl), [core, ui])
})

test('a module with a live advisory is reported by purl and id', async () => {
  const osv = fakeOsv({
    '/querybatch': json(200, { results: [{ vulns: [{ id: 'GHSA-fict-iona-l001' }] }, {}] }),
    '/vulns/GHSA-fict-iona-l001': json(200, { id: 'GHSA-fict-iona-l001' }),
  })
  const report = await findAdvisories(modules, osv)
  assert.deepEqual(report.advisories, [{ purl: core, ids: ['GHSA-fict-iona-l001'] }])
})

test('a withdrawn advisory is left out and a future withdrawal is not', async () => {
  const osv = fakeOsv({
    '/querybatch': json(200, { results: [{ vulns: [{ id: 'GHSA-fict-gone-0001' }] }, { vulns: [{ id: 'GHSA-fict-late-0001' }] }] }),
    '/vulns/GHSA-fict-gone-0001': json(200, { id: 'GHSA-fict-gone-0001', withdrawn: '2026-01-01T00:00:00Z' }),
    '/vulns/GHSA-fict-late-0001': json(200, { id: 'GHSA-fict-late-0001', withdrawn: '2999-01-01T00:00:00Z' }),
  })
  const report = await findAdvisories(modules, osv)
  assert.deepEqual(report.withdrawn, ['GHSA-fict-gone-0001'])
  assert.deepEqual(report.advisories, [{ purl: ui, ids: ['GHSA-fict-late-0001'] }])
})

test('later pages of a result are read and a repeated page token fails', async () => {
  const paged = fakeOsv({
    '/querybatch': json(200, { results: [{ next_page_token: 'page-2' }, {}] }),
    '/query': (body) => json(200, body.page_token === 'page-2' ? { vulns: [{ id: 'GHSA-fict-page-0002' }], next_page_token: 'page-3' } : { vulns: [] }),
    '/vulns/GHSA-fict-page-0002': json(200, { id: 'GHSA-fict-page-0002' }),
  })
  assert.deepEqual((await findAdvisories(modules, paged)).advisories, [{ purl: core, ids: ['GHSA-fict-page-0002'] }])

  const looping = fakeOsv({
    '/querybatch': json(200, { results: [{ next_page_token: 'page-2' }, {}] }),
    '/query': json(200, { next_page_token: 'page-2' }),
  })
  await assert.rejects(findAdvisories(modules, looping), /repeated a page token/)
})

test('an unreachable OSV fails after the retries and never passes', async () => {
  const osv = fakeOsv({ '/querybatch': () => { throw new Error('network down') } })
  await assert.rejects(findAdvisories(modules, osv), /OSV did not answer .*querybatch: network down/)
  assert.equal(osv.calls.length, 4)
})

test('a server error is retried, and a client error fails at once', async () => {
  const recovering = fakeOsv({ '/querybatch': (_, count) => (count < 3 ? json(503, {}) : json(200, { results: [{}, {}] })) })
  assert.equal((await findAdvisories(modules, recovering)).queried, 2)
  assert.equal(recovering.calls.length, 3)

  const failing = fakeOsv({ '/querybatch': json(503, {}) })
  await assert.rejects(findAdvisories(modules, failing), /HTTP 503/)

  const refused = fakeOsv({ '/querybatch': json(400, {}) })
  await assert.rejects(findAdvisories(modules, refused), /HTTP 400/)
  assert.equal(refused.calls.length, 1)
})

test('a malformed or incomplete answer fails', async () => {
  for (const body of [{}, { results: [{}] }, { results: [{}, {}, {}] }, { results: [{ vulns: 'none' }, {}] }, { results: [{ vulns: [{}] }, {}] }]) {
    await assert.rejects(findAdvisories(modules, fakeOsv({ '/querybatch': json(200, body) })), /OSV/)
  }
  const notJson = fakeOsv({ '/querybatch': { ok: true, status: 200, json: async () => { throw new SyntaxError('bad') } } })
  await assert.rejects(findAdvisories(modules, notJson), /not JSON/)
})

test('a lookup that fails or names another advisory fails the audit', async () => {
  const results = { '/querybatch': json(200, { results: [{ vulns: [{ id: 'GHSA-fict-look-0001' }] }, {}] }) }
  await assert.rejects(findAdvisories(modules, fakeOsv({ ...results, '/vulns/GHSA-fict-look-0001': json(404, {}) })), /HTTP 404/)
  await assert.rejects(findAdvisories(modules, fakeOsv({ ...results, '/vulns/GHSA-fict-look-0001': json(200, { id: 'GHSA-fict-else-0001' }) })), /another advisory/)
})

test('no modules is an error, not a pass', async () => {
  await assert.rejects(findAdvisories([], fakeOsv(clean)), /no Gradle modules/)
})

test('the command refuses a report with no modules and a missing argument', () => {
  const directory = mkdtempSync(path.join(tmpdir(), 'gradle-audit-'))
  const empty = path.join(directory, 'empty.txt')
  writeFileSync(empty, "releaseRuntimeClasspath - Runtime classpath of '/release'.\nNo dependencies\n")
  const run = (...args) => {
    try {
      execFileSync(process.execPath, [path.join(import.meta.dirname, 'audit-gradle-advisories.mjs'), ...args], { stdio: 'pipe' })
      return 0
    } catch (error) {
      return error.status
    }
  }
  assert.equal(run(), 2)
  assert.equal(run(empty), 2)
})

test('the command exits 1 on a live advisory and 0 on a clean report', async () => {
  const directory = mkdtempSync(path.join(tmpdir(), 'gradle-audit-'))
  const report = path.join(directory, 'report.txt')
  writeFileSync(report, "releaseRuntimeClasspath - Runtime classpath of '/release'.\n+--- org.example:fictional-core:1.0.0\n\\--- org.example:fictional-ui:1.12.1\n")
  const vulnerable = fakeOsv({
    '/querybatch': json(200, { results: [{}, { vulns: [{ id: 'GHSA-fict-main-0001' }] }] }),
    '/vulns/GHSA-fict-main-0001': json(200, { id: 'GHSA-fict-main-0001' }),
  })
  assert.equal(await main([report], vulnerable), 1)
  assert.equal(await main([report], fakeOsv(clean)), 0)
})
