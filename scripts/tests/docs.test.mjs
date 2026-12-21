import assert from 'node:assert/strict'
import { mkdtempSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs'
import { tmpdir } from 'node:os'
import { join } from 'node:path'
import { test } from 'node:test'
import { fileURLToPath } from 'node:url'
import { readSdkVersion, renderSdkVersion } from '../../docs/.vitepress/sdk-version.mjs'

const root = fileURLToPath(new URL('../../', import.meta.url))

function fixture(t, contents) {
  const directory = mkdtempSync(join(tmpdir(), 'max-cmp-docs-test-'))
  t.after(() => rmSync(directory, { recursive: true, force: true }))
  const properties = join(directory, 'gradle.properties')
  writeFileSync(properties, contents)
  return properties
}

test('site reads an upgraded canonical version without a package version', (t) => {
  assert.equal(readSdkVersion(fixture(t, 'GROUP=dev.garbage.max.cmp\nVERSION_NAME=1.0.1\n')), '1.0.1')
})

test('site rejects missing, duplicate, prefixed and suffixed SDK versions', (t) => {
  for (const contents of ['', 'VERSION_NAME=1.0.0\nVERSION_NAME=1.0.1\n',
    'VERSION_NAME=v1.0.0\n', 'VERSION_NAME=01.0.0\n', 'VERSION_NAME=1.0.0-SNAPSHOT\n']) {
    assert.throws(() => readSdkVersion(fixture(t, contents)), /VERSION_NAME/)
  }
})

test('version substitution covers inline text and copyable dependency code fences', () => {
  const markdown = '**{{ sdkVersion }}**\n```kotlin\nimplementation("dev.garbage.max.cmp:max-cmp-compose:{{ sdkVersion }}")\n```\nMAX 13.7.0 / UMP 3.1.0'
  const rendered = renderSdkVersion(markdown, '1.0.1')
  assert.ok(rendered.includes('**1.0.1**'))
  assert.ok(rendered.includes('max-cmp-compose:1.0.1"'))
  assert.ok(rendered.includes('MAX 13.7.0 / UMP 3.1.0'))
  assert.ok(!rendered.includes('{{'))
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

test('both languages use the published SDK and Kotlin linkage task', () => {
  for (const prefix of ['docs', 'docs/zh']) {
    const installation = readFileSync(join(root, prefix, 'guide/installation.md'), 'utf8')
    assert.equal((installation.match(/max-cmp-(?:compose|core):\{\{ sdkVersion \}\}/g) || []).length, 2)
    const ios = readFileSync(join(root, prefix, 'guide/ios.md'), 'utf8')
    for (const page of [installation, ios]) {
      assert.ok(page.includes(':shared:integrateLinkagePackage'))
      assert.ok(page.includes('XCODEPROJ_PATH='))
    }
    assert.ok(readFileSync(join(root, prefix, 'guide/compatibility.md'), 'utf8').includes('| {{ sdkVersion }} |'))
    const files = [join(root, prefix, 'index.md'), ...readdirSync(join(root, prefix, 'guide')).map((name) => join(root, prefix, 'guide', name))]
    for (const path of files) {
      const text = readFileSync(path, 'utf8')
      assert.doesNotMatch(text, /dev\.garbage\.max\.cmp:max-cmp-(?:compose|core):\d/)
      assert.doesNotMatch(text, /id\("dev\.garbage\.max\.cmp\./)
      assert.doesNotMatch(text, /MAX CMP \d+\.\d+\.\d+/)
    }
  }
})
