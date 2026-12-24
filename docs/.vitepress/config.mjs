import { existsSync } from 'node:fs'
import { fileURLToPath } from 'node:url'
import { defineConfig } from 'vitepress'
import { readSdkVersion, sdkVersionPlugin } from './sdk-version.mjs'

const version = readSdkVersion(fileURLToPath(new URL('../../gradle.properties', import.meta.url)))
const repository = process.env.GITHUB_REPOSITORY || 'GarbageCan1024/max-compose-multiplatform'
const [owner, name] = repository.split('/')
const branch = process.env.DOCS_BRANCH || 'master'
const repoUrl = `https://github.com/${repository}`
const siteUrl = `https://${owner.toLowerCase()}.github.io/${name}/`
// Guide-only previews can run without the Android and iOS toolchains.
const apiLink = existsSync(new URL('../public/api/index.html', import.meta.url))
  ? '/api/index.html'
  : `${siteUrl}api/`

const guides = {
  en: [
    ['Get started', [
      ['Installation', 'installation'], ['Compatibility', 'compatibility'],
      ['Android host', 'android'], ['iOS host', 'ios'],
      ['Initialization', 'initialization'], ['Placements', 'placements'],
    ]],
    ['Ad formats', [
      ['Full-screen ads & preloading', 'full-screen'], ['Banner', 'banner'],
      ['Native layouts', 'native-layouts'], ['Native feeds', 'native-feeds'],
      ['App Open', 'app-open'],
    ]],
    ['Configuration & testing', [
      ['Consent, UMP & ATT', 'consent'], ['Mediation & publisher', 'mediation'],
      ['Revenue & diagnostics', 'diagnostics'], ['Logging', 'logging'],
      ['MAX capabilities & limits', 'limitations'],
    ]],
    ['Contributing', [
      ['Run the included apps', 'run-apps'],
    ]],
  ],
  zh: [
    ['开始接入', [
      ['引入依赖', 'installation'], ['兼容版本', 'compatibility'],
      ['Android 宿主', 'android'], ['iOS 宿主', 'ios'],
      ['初始化', 'initialization'], ['广告位', 'placements'],
    ]],
    ['广告格式', [
      ['全屏广告与预加载', 'full-screen'], ['Banner', 'banner'],
      ['Native 自定义布局', 'native-layouts'], ['Native 信息流', 'native-feeds'],
      ['App Open', 'app-open'],
    ]],
    ['配置与测试', [
      ['同意管理、UMP 与 ATT', 'consent'], ['中介与发布商', 'mediation'],
      ['收入与诊断', 'diagnostics'], ['日志', 'logging'],
      ['MAX 能力与限制', 'limitations'],
    ]],
    ['参与贡献', [
      ['运行仓库内应用', 'run-apps'],
    ]],
  ],
}

function theme(locale) {
  const zh = locale === 'zh'
  const prefix = zh ? '/zh' : ''
  return {
    nav: [
      { text: zh ? '接入指南' : 'Guide', link: `${prefix}/guide/installation` },
      { text: zh ? '广告格式' : 'Ad formats', link: `${prefix}/guide/full-screen` },
      { text: zh ? 'API 参考' : 'API reference', link: apiLink, target: '_blank', rel: 'noopener' },
      { text: `v${version}`, link: `${prefix}/guide/compatibility` },
    ],
    sidebar: guides[locale].map(([text, pages]) => ({
      text,
      items: pages.map(([text, slug]) => ({ text, link: `${prefix}/guide/${slug}` })),
    })),
    editLink: { pattern: `${repoUrl}/edit/${branch}/docs/:path`, text: zh ? '在 GitHub 上编辑此页' : 'Edit this page on GitHub' },
    outline: { label: zh ? '本页目录' : 'On this page', level: [2, 3] },
    docFooter: { prev: zh ? '上一页' : 'Previous page', next: zh ? '下一页' : 'Next page' },
    darkModeSwitchLabel: zh ? '主题模式' : 'Appearance',
    sidebarMenuLabel: zh ? '菜单' : 'Menu',
    returnToTopLabel: zh ? '返回顶部' : 'Return to top',
    footer: {
      message: `<a href="${repoUrl}/blob/${branch}/LICENSE">Apache License 2.0</a>`,
    },
  }
}

export default defineConfig({
  title: 'MAX CMP',
  description: 'AppLovin MAX for Kotlin and Compose Multiplatform on Android and iOS.',
  base: `/${name}/`,
  cleanUrls: false,
  sitemap: { hostname: siteUrl },
  locales: {
    root: { label: 'English', lang: 'en', themeConfig: theme('en') },
    zh: { label: '简体中文', lang: 'zh-CN', description: '面向 Android 与 iOS 的 AppLovin MAX Kotlin／Compose Multiplatform SDK。', themeConfig: theme('zh') },
  },
  themeConfig: {
    logo: '/logo.svg',
    socialLinks: [{ icon: 'github', link: repoUrl }],
    search: {
      provider: 'local',
      options: {
        locales: {
          zh: { translations: {
            button: { buttonText: '搜索文档', buttonAriaLabel: '搜索文档' },
            modal: { noResultsText: '没有找到相关结果', resetButtonTitle: '清除搜索', footer: { selectText: '选择', navigateText: '切换', closeText: '关闭' } },
          } },
        },
      },
    },
  },
  markdown: {
    languageAlias: { xcconfig: 'ini' },
    config: (markdown) => markdown.use(sdkVersionPlugin(version)),
  },
})
