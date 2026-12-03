import { readFileSync } from 'node:fs'
import { fileURLToPath } from 'node:url'

import { gradleRuntimeModules } from './create-sbom.mjs'

const OSV = 'https://api.osv.dev/v1'
const BATCH_SIZE = 1000
export const RETRY_DELAYS_MS = [2000, 5000, 15000]

const sleep = (ms) => new Promise((resolve) => setTimeout(resolve, ms))

export const mavenPurl = ({ group, name, version }) => `pkg:maven/${group}/${name}@${version}`

async function postJson(url, body, { fetchImpl, delays, wait }) {
  let failure
  for (let attempt = 0; attempt <= delays.length; attempt += 1) {
    if (attempt > 0) await wait(delays[attempt - 1])
    let response
    try {
      response = await fetchImpl(url, {
        method: body === undefined ? 'GET' : 'POST',
        headers: body === undefined ? {} : { 'content-type': 'application/json' },
        body: body === undefined ? undefined : JSON.stringify(body),
      })
    } catch (error) {
      failure = new Error(`OSV did not answer ${url}: ${error.message ?? error}`)
      continue
    }
    if (response.ok) {
      try {
        return await response.json()
      } catch {
        throw new Error(`OSV answered ${url} with a body that is not JSON.`)
      }
    }
    failure = new Error(`OSV answered ${url} with HTTP ${response.status}.`)
    if (response.status < 500 && response.status !== 429) throw failure
  }
  throw failure
}

const advisoryIds = (vulns, purl) => {
  if (vulns === undefined) return []
  if (!Array.isArray(vulns)) throw new Error(`OSV returned a malformed advisory list for ${purl}.`)
  return vulns.map((vuln) => {
    if (typeof vuln?.id !== 'string' || vuln.id.length === 0) throw new Error(`OSV returned an advisory without an id for ${purl}.`)
    return vuln.id
  })
}

async function remainingPages(purl, token, options) {
  const ids = []
  const seen = new Set()
  let pageToken = token
  while (pageToken) {
    if (seen.has(pageToken)) throw new Error(`OSV repeated a page token for ${purl}.`)
    seen.add(pageToken)
    const body = await postJson(`${OSV}/query`, { package: { purl }, page_token: pageToken }, options)
    ids.push(...advisoryIds(body?.vulns, purl))
    pageToken = body?.next_page_token
  }
  return ids
}

export async function findAdvisories(modules, { fetchImpl = fetch, delays = RETRY_DELAYS_MS, wait = sleep } = {}) {
  if (!Array.isArray(modules) || modules.length === 0) throw new Error('There are no Gradle modules to audit.')
  const options = { fetchImpl, delays, wait }
  const purls = [...new Set(modules.map(mavenPurl))]
  const found = new Map()
  for (let start = 0; start < purls.length; start += BATCH_SIZE) {
    const batch = purls.slice(start, start + BATCH_SIZE)
    const body = await postJson(`${OSV}/querybatch`, { queries: batch.map((purl) => ({ package: { purl } })) }, options)
    if (!Array.isArray(body?.results) || body.results.length !== batch.length) {
      throw new Error(`OSV answered ${batch.length} queries with ${Array.isArray(body?.results) ? body.results.length : 'no'} results.`)
    }
    for (const [index, result] of body.results.entries()) {
      const purl = batch[index]
      const ids = advisoryIds(result?.vulns, purl)
      if (result?.next_page_token) ids.push(...(await remainingPages(purl, result.next_page_token, options)))
      if (ids.length > 0) found.set(purl, [...new Set(ids)])
    }
  }
  const withdrawn = new Set()
  for (const id of new Set([...found.values()].flat())) {
    const advisory = await postJson(`${OSV}/vulns/${encodeURIComponent(id)}`, undefined, options)
    if (advisory?.id !== id) throw new Error(`OSV returned another advisory when asked for ${id}.`)
    if (typeof advisory.withdrawn === 'string' && Date.parse(advisory.withdrawn) <= Date.now()) withdrawn.add(id)
  }
  const advisories = []
  for (const [purl, ids] of found) {
    const live = ids.filter((id) => !withdrawn.has(id))
    if (live.length > 0) advisories.push({ purl, ids: live })
  }
  return { queried: purls.length, advisories, withdrawn: [...withdrawn] }
}

export async function main(argv, options = {}) {
  if (argv.length !== 1) throw new Error('usage: audit-gradle-advisories.mjs <gradle dependency report>')
  const modules = gradleRuntimeModules(readFileSync(argv[0], 'utf8'))
  const report = await findAdvisories(modules, options)
  for (const id of report.withdrawn) console.log(`Left out ${id}, which its publisher withdrew.`)
  if (report.advisories.length > 0) {
    for (const { purl, ids } of report.advisories) console.error(`${purl}: ${ids.join(', ')}`)
    console.error(`${report.advisories.length} of ${report.queried} Gradle modules have OSV advisories.`)
    return 1
  }
  console.log(`No OSV advisories in the ${report.queried} Gradle modules of the release runtime classpath.`)
  return 0
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  try {
    process.exitCode = await main(process.argv.slice(2))
  } catch (error) {
    console.error(error.message)
    process.exitCode = 2
  }
}
