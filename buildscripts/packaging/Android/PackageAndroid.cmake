# SPDX-License-Identifier: GPL-3.0-only

set_target_properties(MuseScoreStudio PROPERTIES
    QT_ANDROID_APP_NAME "MuseScore Studio"
    QT_ANDROID_APP_ICON "@mipmap/ic_launcher"
    QT_ANDROID_PACKAGE_NAME "org.musescore.studio.experimental"
    QT_ANDROID_VERSION_NAME "${MUSE_APP_VERSION}"
    QT_ANDROID_PACKAGE_SOURCE_DIR "${CMAKE_CURRENT_LIST_DIR}"
)

# Qt's Android TLS backend is shipped as a plugin, but Android does not expose
# the OpenSSL ABI that it expects to applications. Bundle the matching OpenSSL
# 3 runtime so QNetworkAccessManager can make HTTPS requests (MuseHub, sign-in,
# and cloud sync). Pin the helper and its prebuilt libraries to a revision.
include(FetchContent)
FetchContent_Declare(android_openssl
    URL https://github.com/KDAB/android_openssl/archive/b71f1470962019bd89534a2919f5925f93bc5779.zip
    URL_HASH SHA256=9277d62ecdb4809801e2c369e0a639c154e0d9137e8d60863b44bf07d16ed5b3
    DOWNLOAD_EXTRACT_TIMESTAMP TRUE
)
FetchContent_GetProperties(android_openssl)
if(NOT android_openssl_POPULATED)
    FetchContent_Populate(android_openssl)
endif()
include(${android_openssl_SOURCE_DIR}/android_openssl.cmake)
add_android_openssl_libraries(MuseScoreStudio)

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
