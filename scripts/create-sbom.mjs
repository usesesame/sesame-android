import { createHash } from 'node:crypto'
import { execFileSync } from 'node:child_process'
import { readFileSync, writeFileSync } from 'node:fs'
import path from 'node:path'
import { fileURLToPath } from 'node:url'

const ANDROID_TARGETS = ['aarch64-linux-android', 'x86_64-linux-android']

const MODULE_LINE = /^([^\s:]+):([^\s:]+)(?::(\{strictly [^}\s]+\}|[^\s{}]+))?(?: -> ([^\s]+))?(?: \(([*cn])\))?$/

export function gradleRuntimeModules(dependencyReport) {
  const modules = new Map()
  for (const line of dependencyReport.split('\n')) {
    const entry = line.match(/[+\\]--- (.*)$/)?.[1]?.trim()
    if (entry === undefined || entry.startsWith('project ')) continue
    if (/\bFAILED\b/.test(entry)) throw new Error(`Gradle could not resolve ${entry}.`)
    const match = entry.match(MODULE_LINE)
    if (!match) throw new Error(`The dependency report has a line this script cannot read: ${entry}`)
    const [, group, name, requested, resolved, marker] = match
    if (marker === 'c' || marker === 'n') continue
    const version = resolved ?? requested?.replace(/^\{strictly (.*)\}$/, '$1')
    if (!version) throw new Error(`The dependency report names ${group}:${name} without a version.`)
    modules.set(`${group}:${name}:${version}`, { group, name, version })
  }
  if (modules.size === 0) throw new Error('The dependency report lists no runtime modules.')
  return [...modules.values()]
}

export function verifiedArtifactHashes(metadata) {
  const hashes = new Map()
  const components = metadata.matchAll(/<component group="([^"]+)" name="([^"]+)" version="([^"]+)">([\s\S]*?)<\/component>/g)
  for (const [, group, name, version, body] of components) {
    const shipped = []
    for (const [, file, sha256] of body.matchAll(/<artifact name="([^"]+)">\s*<sha256 value="([0-9a-f]{64})"/g)) {
      if (/\.(aar|jar)$/.test(file) && !/-(sources|javadoc)\.jar$/.test(file)) shipped.push({ file, sha256 })
    }
    hashes.set(`${group}:${name}:${version}`, shipped)
  }
  return hashes
}

export function gradleComponents(modules, hashes) {
  return modules.map(({ group, name, version }) => {
    const key = `${group}:${name}:${version}`
    if (!hashes.has(key)) throw new Error(`${key} is missing from gradle/verification-metadata.xml.`)
    const component = {
      type: 'library',
      group,
      name,
      version,
      purl: `pkg:maven/${group}/${name}@${version}`,
    }
    const artifacts = hashes.get(key)
    if (artifacts.length > 0) component.hashes = artifacts.map(({ sha256 }) => ({ alg: 'SHA-256', content: sha256 }))
    return component
  })
}

export function cargoComponents(cargoLock, shippedCrates) {
  return cargoLock
    .split('[[package]]')
    .slice(1)
    .map((block) => {
      const field = (key) => block.match(new RegExp(`^${key} = "([^"]+)"`, 'm'))?.[1]
      return { name: field('name'), version: field('version'), source: field('source'), checksum: field('checksum') }
    })
    .filter(({ name, version, source }) => source && shippedCrates.has(`${name}@${version}`))
    .map(({ name, version, source, checksum }) => {
      const component = { type: 'library', name, version, purl: `pkg:cargo/${name}@${version}` }
      if (checksum) component.hashes = [{ alg: 'SHA-256', content: checksum }]
      if (source.startsWith('git+')) component.externalReferences = [{ type: 'vcs', url: source.slice(4) }]
      return component
    })
}

export function shippedCrates(treeOutput) {
  const crates = new Set()
  for (const line of treeOutput.split('\n')) {
    const match = line.match(/^(\S+) v(\S+)/)
    if (match) crates.add(`${match[1]}@${match[2]}`)
  }
  if (crates.size === 0) throw new Error('cargo tree listed no crates.')
  return crates
}

export function rustStdComponent(toolchain) {
  const channel = toolchain.match(/^channel = "([^"]+)"$/m)?.[1]
  if (!channel) throw new Error('rust-toolchain.toml has no channel.')
  return { type: 'library', name: 'rust-std', version: channel, purl: `pkg:generic/rust-std@${channel}` }
}

export function bom({ version, commit, timestamp, components }) {
  const sorted = [...components].sort((left, right) => left.purl.localeCompare(right.purl))
  const body = {
    bomFormat: 'CycloneDX',
    specVersion: '1.6',
    version: 1,
    metadata: {
      timestamp,
      component: {
        type: 'application',
        name: 'sesame-android',
        version,
        purl: `pkg:github/usesesame/sesame-android@${commit}`,
      },
    },
    components: sorted,
  }
  const digest = createHash('sha256').update(JSON.stringify(body)).digest('hex')
  const uuid = `${digest.slice(0, 8)}-${digest.slice(8, 12)}-5${digest.slice(13, 16)}-8${digest.slice(17, 20)}-${digest.slice(20, 32)}`
  return { ...body, serialNumber: `urn:uuid:${uuid}` }
}

export function versionName(buildScript) {
  const match = buildScript.match(/versionName = "([^"]+)"/)
  if (!match) throw new Error('app/build.gradle.kts has no versionName.')
  return match[1]
}

function main(argv) {
  const [dependencyReportPath, output] = argv
  if (!dependencyReportPath || !output || argv.length !== 2) {
    throw new Error('usage: create-sbom.mjs <gradle dependency report> <output.cdx.json>')
  }
  const root = path.resolve(import.meta.dirname, '..')
  const read = (file) => readFileSync(path.join(root, file), 'utf8')
  const git = (...args) => execFileSync('git', args, { cwd: root, encoding: 'utf8' }).trim()
  const tree = ANDROID_TARGETS.map((target) =>
    execFileSync(
      'cargo',
      ['tree', '--locked', '-p', 'sesame-mobile', '-e', 'normal,no-proc-macro', '--target', target, '--prefix', 'none'],
      { cwd: path.join(root, 'rust'), encoding: 'utf8' },
    ),
  ).join('\n')
  const components = [
    ...gradleComponents(gradleRuntimeModules(readFileSync(dependencyReportPath, 'utf8')), verifiedArtifactHashes(read('gradle/verification-metadata.xml'))),
    ...cargoComponents(read('rust/Cargo.lock'), shippedCrates(tree)),
    rustStdComponent(read('rust-toolchain.toml')),
  ]
  const commit = git('rev-parse', 'HEAD')
  const timestamp = new Date(Number(git('show', '-s', '--format=%ct', 'HEAD')) * 1000).toISOString()
  const document = bom({ version: versionName(read('app/build.gradle.kts')), commit, timestamp, components })
  writeFileSync(output, `${JSON.stringify(document, null, 2)}\n`)
  console.log(`${output}: ${components.length} components`)
}

if (process.argv[1] === fileURLToPath(import.meta.url)) {
  try {
    main(process.argv.slice(2))
  } catch (error) {
    console.error(error.message)
    process.exitCode = 1
  }
}
