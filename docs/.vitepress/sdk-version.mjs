import { readFileSync } from 'node:fs'

// Read the canonical file, never a package.json version or an environment override.
export function readSdkVersion(propertiesPath) {
  const properties = readFileSync(propertiesPath, 'utf8')
  const definitions = [...properties.matchAll(/^[\t ]*VERSION_NAME[\t ]*=[\t ]*([^\r\n]*)$/gm)]
  if (definitions.length !== 1) {
    throw new Error('Root gradle.properties must define VERSION_NAME exactly once.')
  }
  const version = definitions[0][1].trim()
  if (!/^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$/.test(version)) {
    throw new Error('VERSION_NAME must be MAJOR.MINOR.PATCH, without a prefix or suffix.')
  }
  return version
}

export function renderSdkVersion(markdown, version) {
  return markdown.replace(/\{\{\s*sdkVersion\s*\}\}/g, version)
}

export function sdkVersionPlugin(version) {
  return (markdown) => {
    // Run before Markdown parsing so code fences, inline code and search agree.
    markdown.core.ruler.before('normalize', 'sdk-version', (state) => {
      state.src = renderSdkVersion(state.src, version)
    })
  }
}
