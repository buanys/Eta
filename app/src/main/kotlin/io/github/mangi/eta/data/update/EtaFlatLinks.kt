package io.github.mangi.eta.data.update

/**
 * Eta 仓库与更新链接集中配置。
 */
internal object EtaFlatLinks {
    const val REPO_URL = "https://github.com/buanys/Eta"
    const val ISSUES_URL = "https://github.com/buanys/Eta/issues"
    const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/buanys/Eta/releases/latest"
    const val LATEST_RELEASE_WEB_URL = "https://github.com/buanys/Eta/releases/latest"
    const val UPSTREAM_REPO_URL = "https://github.com/Mangi-11/Eta"

    const val DEFAULT_QUARK_URL = ""
    const val DEFAULT_QUARK_PASSCODE = ""

    const val DEFAULT_BAIDU_URL = ""
    const val DEFAULT_BAIDU_PASSCODE = ""

    const val UPDATE_MANIFEST_BRANCH = "main"
    const val UPDATE_MANIFEST_RAW_URL =
        "https://raw.githubusercontent.com/buanys/Eta/$UPDATE_MANIFEST_BRANCH/update.json"
    const val CHANGELOG_WEB_URL =
        "https://github.com/buanys/Eta/blob/$UPDATE_MANIFEST_BRANCH/CHANGELOG.md"

    /** 无缓存实时反代优先，末位直连 raw 兜底。 */
    val UPDATE_MANIFEST_URLS: List<String> = listOf(
        "https://gh-proxy.com/$UPDATE_MANIFEST_RAW_URL",
        "https://ghfast.top/$UPDATE_MANIFEST_RAW_URL",
        "https://ghproxy.net/$UPDATE_MANIFEST_RAW_URL",
        UPDATE_MANIFEST_RAW_URL,
    )
}
