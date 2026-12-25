import assert from 'node:assert/strict'
import { mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { readSdkVersion } from '../../docs/.vitepress/sdk-version.mjs'

const root = fileURLToPath(new URL('../../', import.meta.url))

function fixture(t, contents) {
  const directory = mkdtempSync(join(tmpdir(), 'max-cmp-docs-test-'))
  t.after(() => rmSync(directory, { recursive: true, force: true }))
  const properties = join(directory, 'gradle.properties')
  writeFileSync(properties, contents)
  return properties
}

test('site reads an upgraded canonical version without a package version', (t) => {
  assert.equal(readSdkVersion(fixture(t, 'GROUP=io.github.garbagecan1024\nVERSION_NAME=1.0.1\n')), '1.0.1')
})

test('site rejects missing, duplicate, prefixed and suffixed SDK versions', (t) => {
  for (const contents of ['', 'VERSION_NAME=1.0.0\nVERSION_NAME=1.0.1\n',
    'VERSION_NAME=v1.0.0\n', 'VERSION_NAME=01.0.0\n', 'VERSION_NAME=1.0.0-SNAPSHOT\n']) {
    assert.throws(() => readSdkVersion(fixture(t, contents)), /VERSION_NAME/)
  }
})

test('source Markdown shows the current SDK version without a site build', () => {
  const version = readSdkVersion(join(root, 'gradle.properties'))
  for (const [prefix, label] of [['docs', 'SDK version'], ['docs/zh', 'SDK 版本']]) {
    const home = readFileSync(join(root, prefix, 'index.md'), 'utf8')
    assert.ok(home.includes(`${label} **${version}**`), prefix)
    const table = readFileSync(join(root, prefix, 'guide/compatibility.md'), 'utf8')
    assert.equal(table.match(/^\| MAX CMP \|.*\n.*\n\| ([^|]+?) \|/m)?.[1], version, prefix)
    for (const guide of ['installation.md', 'android.md']) {
      const path = join(root, prefix, 'guide', guide)
      const text = readFileSync(path, 'utf8')
      for (const module of ['max-cmp', 'max-cmp-core']) {
        const coordinate = `io.github.garbagecan1024:${module}:${version}`
        const example = guide === 'installation.md' && module === 'max-cmp-core'
          ? `\`${coordinate}\``
          : `implementation("${coordinate}")`
        assert.ok(text.includes(example), path)
      }
    }
  }
})

test('English and Chinese guides have matching routes and nonempty content', () => {
  const en = join(root, 'docs/guide')
  const zh = join(root, 'docs/zh/guide')
  const routes = readdirSync(en).filter((name) => name.endsWith('.md')).sort()
  assert.equal(routes.length, 17)
  assert.deepEqual(readdirSync(zh).sort(), routes)
  for (const directory of [en, zh]) {
    for (const route of routes) {
      const text = readFileSync(join(directory, route), 'utf8')
      assert.match(text, /^# .+/)
      assert.ok(text.trim().length > 100, route)
      assert.equal((text.match(/^```/gm) || []).length % 2, 0, route)
    }
  }
})

test('both languages use Kotlin linkage and contain no SDK placeholders', () => {
  for (const prefix of ['docs', 'docs/zh']) {
    const installation = readFileSync(join(root, prefix, 'guide/installation.md'), 'utf8')
    const ios = readFileSync(join(root, prefix, 'guide/ios.md'), 'utf8')
    for (const page of [installation, ios]) {
      assert.ok(page.includes(':shared:integrateLinkagePackage'))
      assert.ok(page.includes('XCODEPROJ_PATH='))
    }
    const files = [join(root, prefix, 'index.md'), ...readdirSync(join(root, prefix, 'guide')).map((name) => join(root, prefix, 'guide', name))]
    for (const path of files) {
      const text = readFileSync(path, 'utf8')
      assert.doesNotMatch(text, /\{\{\s*sdkVersion\s*\}\}/, path)
      assert.doesNotMatch(text, /id\("dev\.garbage\.max\.cmp\./)
      assert.doesNotMatch(text, /MAX CMP \d+\.\d+\.\d+/)
    }
  }
})
