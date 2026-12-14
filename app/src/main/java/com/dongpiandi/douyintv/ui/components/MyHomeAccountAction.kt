package com.dongpiandi.douyintv.ui.components

internal enum class MyHomeAccountAction {
    NONE,
    LOGIN,
    RE_LOGIN,
    LOGOUT,
}

internal fun myHomeAccountAction(
    isLoggedIn: Boolean,
    profileLoaded: Boolean,
    profileLoading: Boolean,
): MyHomeAccountAction = when {
    !isLoggedIn -> MyHomeAccountAction.LOGIN
    profileLoaded -> MyHomeAccountAction.LOGOUT
    profileLoading -> MyHomeAccountAction.NONE
    else -> MyHomeAccountAction.RE_LOGIN
}
