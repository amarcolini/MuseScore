# SPDX-License-Identifier: GPL-3.0-only

set_target_properties(MuseScoreStudio PROPERTIES
    QT_ANDROID_APP_NAME "MuseScore Studio"
    QT_ANDROID_PACKAGE_NAME "org.musescore.studio.experimental"
    QT_ANDROID_VERSION_NAME "${MUSE_APP_VERSION}"
    QT_ANDROID_PACKAGE_SOURCE_DIR "${CMAKE_CURRENT_LIST_DIR}"
)

qt_add_android_permission(MuseScoreStudio
    NAME android.permission.BLUETOOTH_SCAN
    ATTRIBUTES usesPermissionFlags neverForLocation
)
qt_add_android_permission(MuseScoreStudio NAME android.permission.BLUETOOTH_CONNECT)
qt_add_android_permission(MuseScoreStudio
    NAME android.permission.BLUETOOTH
    ATTRIBUTES maxSdkVersion 30
)
qt_add_android_permission(MuseScoreStudio
    NAME android.permission.BLUETOOTH_ADMIN
    ATTRIBUTES maxSdkVersion 30
)
qt_add_android_permission(MuseScoreStudio
    NAME android.permission.ACCESS_FINE_LOCATION
    ATTRIBUTES maxSdkVersion 30
)

# Android apps have no desktop installation directory. Make the editor's
# built-in data available through the read-only Qt resource filesystem.
set(studio_share_dir "${PROJECT_SOURCE_DIR}/share")
file(GLOB_RECURSE studio_android_assets CONFIGURE_DEPENDS
    "${studio_share_dir}/styles/*.mss"
    "${studio_share_dir}/sound/MS Basic.sf3"
    "${studio_share_dir}/templates/*.drm"
    "${studio_share_dir}/templates/*.json"
    "${studio_share_dir}/templates/*.mscx"
    "${studio_share_dir}/templates/*.mscz"
    "${studio_share_dir}/wallpapers/*.png"
    "${studio_share_dir}/workspaces/*.mws"
)
qt_add_resources(MuseScoreStudio "studio_android_assets"
    PREFIX "/studio"
    BASE "${studio_share_dir}"
    BIG_RESOURCES
    FILES ${studio_android_assets}
)
