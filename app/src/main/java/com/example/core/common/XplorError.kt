package com.example.core.common

enum class XplorErrorCode {
    ADB_PAIRING_FAILED,
    CONNECTION_REFUSED,
    PORT_CHANGED,
    WIRELESS_DEBUGGING_DISABLED,
    SHELL_TERMINATED,
    DIRECTORY_NOT_FOUND,
    PERMISSION_DENIED,
    INSUFFICIENT_STORAGE,
    FILE_ALREADY_EXISTS,
    INVALID_FILENAME,
    STORAGE_UNAVAILABLE,
    DEVICE_REBOOT_REAUTH_REQUIRED,
    OPERATION_INTERRUPTED,
    ARCHIVE_UNSUPPORTED_FORMAT,
    ARCHIVE_PASSWORD_REQUIRED,
    ARCHIVE_CORRUPT,
    PATH_OUTSIDE_BOUNDARY,
    UNKNOWN
}

data class XplorError(
    val code: XplorErrorCode,
    val title: String,
    val message: String,
    val suggestedAction: String,
    val technicalDetail: String? = null
) {
    companion object {
        fun pairingFailed(detail: String? = null) = XplorError(
            code = XplorErrorCode.ADB_PAIRING_FAILED,
            title = "Wireless Pairing Failed",
            message = "Could not complete SPAKE2 pairing with Android Wireless Debugging.",
            suggestedAction = "Verify the 6-digit pairing code and pairing port match the active Wireless Debugging pairing dialog, and ensure pairing stays open on screen.",
            technicalDetail = detail
        )

        fun connectionRefused(host: String, port: Int, detail: String? = null) = XplorError(
            code = XplorErrorCode.CONNECTION_REFUSED,
            title = "ADB Connection Refused",
            message = "Unable to reach local ADB Wireless Debugging at $host:$port.",
            suggestedAction = "Confirm Wireless Debugging is toggled ON in Developer Options, then tap Reconnect or re-discover the port.",
            technicalDetail = detail
        )

        fun portChanged(detail: String? = null) = XplorError(
            code = XplorErrorCode.PORT_CHANGED,
            title = "ADB Port Changed",
            message = "Android assigned a new Wireless Debugging port after toggling Wi-Fi or rebooting.",
            suggestedAction = "Run NSD auto-discovery or enter the current IP & port shown under Wireless Debugging.",
            technicalDetail = detail
        )

        fun wirelessDebuggingDisabled(detail: String? = null) = XplorError(
            code = XplorErrorCode.WIRELESS_DEBUGGING_DISABLED,
            title = "Wireless Debugging Required",
            message = "No active Wireless Debugging service was found on this device.",
            suggestedAction = "Open Developer Options, enable Wireless Debugging, and return to XPLOR to pair or connect.",
            technicalDetail = detail
        )

        fun shellTerminated(detail: String? = null) = XplorError(
            code = XplorErrorCode.SHELL_TERMINATED,
            title = "ADB Shell Session Closed",
            message = "The persistent ADB shell session disconnected unexpectedly.",
            suggestedAction = "Tap Reconnect in the ADB Bridge panel to restore restricted directory access.",
            technicalDetail = detail
        )

        fun directoryNotFound(path: String, detail: String? = null) = XplorError(
            code = XplorErrorCode.DIRECTORY_NOT_FOUND,
            title = "Folder Not Found",
            message = "The directory \"$path\" does not exist or was removed.",
            suggestedAction = "Navigate back to the parent folder and refresh.",
            technicalDetail = detail
        )

        fun permissionDenied(path: String, isRestricted: Boolean, detail: String? = null) = XplorError(
            code = XplorErrorCode.PERMISSION_DENIED,
            title = if (isRestricted) "Restricted Android Directory" else "Permission Denied",
            message = if (isRestricted) {
                "Android restricts direct access to \"$path\". Grant All Files Access, SAF folder access, or connect XPLOR's ADB Bridge."
            } else {
                "Access to \"$path\" was denied by the Android OS or filesystem permissions."
            },
            suggestedAction = if (isRestricted) {
                "Connect the built-in ADB Bridge via Wireless Debugging, or grant folder access if your Android version permits SAF."
            } else {
                "Grant All Files Access in System Settings or verify folder ownership."
            },
            technicalDetail = detail
        )

        fun insufficientStorage(requiredBytes: Long? = null, availableBytes: Long? = null) = XplorError(
            code = XplorErrorCode.INSUFFICIENT_STORAGE,
            title = "Insufficient Storage Space",
            message = if (requiredBytes != null && availableBytes != null) {
                "Need ${Formatters.bytes(requiredBytes)} free, but only ${Formatters.bytes(availableBytes)} is available."
            } else {
                "Not enough free space on the destination volume to complete this operation."
            },
            suggestedAction = "Free up space on internal storage and retry the transfer."
        )

        fun fileAlreadyExists(path: String) = XplorError(
            code = XplorErrorCode.FILE_ALREADY_EXISTS,
            title = "Item Already Exists",
            message = "\"${PathUtils.nameOf(path)}\" already exists at the destination.",
            suggestedAction = "Choose Replace, Skip, or Keep Both (Auto-Rename)."
        )

        fun invalidFilename(name: String) = XplorError(
            code = XplorErrorCode.INVALID_FILENAME,
            title = "Invalid File Name",
            message = "\"$name\" contains unsupported characters or is empty.",
            suggestedAction = "Avoid '/' or control characters and keep names under 255 characters."
        )

        fun storageUnavailable(detail: String? = null) = XplorError(
            code = XplorErrorCode.STORAGE_UNAVAILABLE,
            title = "Storage Unavailable",
            message = "External shared storage is currently unmounted or inaccessible.",
            suggestedAction = "Check storage permissions or wait for storage media to finish mounting.",
            technicalDetail = detail
        )

        fun deviceRebooted(detail: String? = null) = XplorError(
            code = XplorErrorCode.DEVICE_REBOOT_REAUTH_REQUIRED,
            title = "Reconnect Required After Reboot",
            message = "Android stops Wireless Debugging and changes the connection port when the device restarts.",
            suggestedAction = "Re-enable Wireless Debugging in Developer Options and tap Connect.",
            technicalDetail = detail
        )

        fun operationInterrupted(completedItems: Int, totalItems: Int, detail: String? = null) = XplorError(
            code = XplorErrorCode.OPERATION_INTERRUPTED,
            title = "Operation Interrupted",
            message = "Completed $completedItems of $totalItems items before interruption.",
            suggestedAction = "Review partially transferred items and resume or retry remaining items.",
            technicalDetail = detail
        )

        fun unsupportedArchive(ext: String, detail: String? = null) = XplorError(
            code = XplorErrorCode.ARCHIVE_UNSUPPORTED_FORMAT,
            title = "Unsupported Archive Format",
            message = "Format \".$ext\" cannot be decoded by XPLOR's open-source archive codecs.",
            suggestedAction = "Use ZIP, 7Z, TAR, TAR.GZ, TAR.BZ2, GZIP, or BZIP2 archives.",
            technicalDetail = detail
        )

        fun pathOutsideBoundary(path: String) = XplorError(
            code = XplorErrorCode.PATH_OUTSIDE_BOUNDARY,
            title = "Blocked Path",
            message = "\"$path\" is outside authorized storage boundaries.",
            suggestedAction = "Select a destination inside /storage/emulated/0 or authorized Android storage."
        )
    }
}
