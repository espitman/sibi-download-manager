package com.espitman.sdm.data

internal fun destinationDescriptions(context: android.content.Context, urls: List<String>, group: String,
    manual: Boolean, label: String, batch: Boolean): List<String> {
    val sites = SiteProfiles.rows.value
    val groups = DownloadGroups.get(context)
    val rows = groups.groups.value
    val tree = GroupTree(rows)
    val selected = groups.named(group)
    val resolved = selected?.let(tree::resolved)
    val path = selected?.let(tree::directories).orEmpty()
    val categories = com.espitman.sdm.storage.CategoryFolderStore.get(context).settings.value
    val default = AppRepositories.saveLocation(context).current().displayLabel
    return urls.map { url ->
            val site = sites.matchSite(url)
            val type = com.espitman.sdm.storage.FileCategory.classify(url.substringBefore('?'), null)
            val category = categories.rules[type]?.takeIf { categories.enabled }
            val target = when {
                manual -> "Selected folder · $label"
                resolved != null && (resolved.folder != null || path.isNotEmpty()) ->
                    "Group · " + (listOf(resolved.folderLabel.ifBlank { default }) + path).joinToString(" / ")
                site?.folder != null -> "Site folder · ${site.label}"
                category != null -> "File type · ${category.label}"
                else -> "Default · $default"
            }
            (site?.let { "${it.domain} → " }.orEmpty() + target) + if (!batch && site != null && site.prefix.isNotBlank()) " · Prefix ${site.prefix}" else ""
        }.distinct()
}
