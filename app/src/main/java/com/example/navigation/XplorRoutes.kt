package com.example.navigation

import kotlinx.serialization.Serializable

@Serializable
data object HomeRoute

@Serializable
data class BrowserRoute(val path: String)

@Serializable
data object TransfersRoute

@Serializable
data object BookmarksRoute

@Serializable
data object AdbSettingsRoute
