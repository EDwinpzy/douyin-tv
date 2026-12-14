package com.dongpiandi.douyintv.ui.components

import org.junit.Assert.assertEquals
import org.junit.Test

class MyHomeAccountActionTest {
    @Test
    fun showsLoginWithoutSession() {
        assertEquals(
            MyHomeAccountAction.LOGIN,
            myHomeAccountAction(
                isLoggedIn = false,
                profileLoaded = false,
                profileLoading = false,
            ),
        )
    }

    @Test
    fun showsLogoutWhenAccountLoaded() {
        assertEquals(
            MyHomeAccountAction.LOGOUT,
            myHomeAccountAction(
                isLoggedIn = true,
                profileLoaded = true,
                profileLoading = false,
            ),
        )
    }

    @Test
    fun showsReloginWhenAccountIsNotLoaded() {
        assertEquals(
            MyHomeAccountAction.RE_LOGIN,
            myHomeAccountAction(
                isLoggedIn = true,
                profileLoaded = false,
                profileLoading = false,
            ),
        )
    }

    @Test
    fun hidesActionWhileProfileIsLoading() {
        assertEquals(
            MyHomeAccountAction.NONE,
            myHomeAccountAction(
                isLoggedIn = true,
                profileLoaded = false,
                profileLoading = true,
            ),
        )
    }
}
