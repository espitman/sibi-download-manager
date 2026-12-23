package com.espitman.sdm.storage

data class PersistedSaveLocation(
    val treeUri: String?,
    val displayLabel: String,
) {
    companion object {
        val DEFAULT = PersistedSaveLocation(
            treeUri = null,
            displayLabel = SaveLocationLabels.DEFAULT,
        )
    }
}

sealed interface ActiveSaveLocation {
    val displayLabel: String

    data class AppSpecific(
        override val displayLabel: String = SaveLocationLabels.DEFAULT,
    ) : ActiveSaveLocation

    data class UserTree(
        val treeUri: String,
        override val displayLabel: String,
    ) : ActiveSaveLocation
}

enum class SaveLocationRecovery(val message: String) {
    InvalidUri("Save location is invalid. Choose a writable folder in Settings."),
    PermissionRevoked("Folder access was revoked. Choose a writable folder in Settings."),
    TreeDeleted("Selected folder was deleted. Choose a writable folder in Settings."),
    ProviderUnavailable("Selected folder is unavailable. Choose a writable folder in Settings."),
    NotWritable("Could not write to the selected folder. Choose a writable folder in Settings."),
}

data class ResolvedSaveLocation(
    val location: ActiveSaveLocation,
    val recovery: SaveLocationRecovery? = null,
) {
    val displayLabel: String get() = location.displayLabel
    val treeUri: String? get() = (location as? ActiveSaveLocation.UserTree)?.treeUri

    companion object {
        fun appSpecific(
            displayLabel: String = SaveLocationLabels.DEFAULT,
            recovery: SaveLocationRecovery? = null,
        ) = ResolvedSaveLocation(ActiveSaveLocation.AppSpecific(displayLabel), recovery)

        fun userTree(treeUri: String, displayLabel: String) =
            ResolvedSaveLocation(ActiveSaveLocation.UserTree(treeUri, displayLabel))
    }
}

sealed interface SaveLocationPickerResult {
    data class Accepted(val displayLabel: String) : SaveLocationPickerResult
    data object Canceled : SaveLocationPickerResult
    data class Failed(val message: String) : SaveLocationPickerResult
}
