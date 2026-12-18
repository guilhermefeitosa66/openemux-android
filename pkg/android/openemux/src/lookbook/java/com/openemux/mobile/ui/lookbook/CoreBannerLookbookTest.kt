package com.openemux.mobile.ui.lookbook

import android.app.Application
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.openemux.mobile.ui.BannerAction
import com.openemux.mobile.ui.CoreBannerFace
import com.retroarch.R
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The emulators' banner (issue 1393): the shelf's and a console page's faces, a download running and one stopped. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = Application::class, qualifiers = WINDOW)
class CoreBannerLookbookTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun coreBanner() = Lookbook(compose).apply {
        val src = "ui/CoreBanner.kt"
        shot("core-banner", "ShelfCoreBanner", src, state = "shelf") {
            CoreBannerFace(
                stringResource(R.string.core_banner_shelf_title),
                pluralStringResource(R.plurals.core_banner_shelf_body, 3, "Game Boy Advance", 3),
                actions = listOf(BannerAction(stringResource(R.string.core_banner_download)) {}),
            )
        }
        shot("core-banner", "ConsoleCoreBanner", src, state = "console") {
            CoreBannerFace(
                stringResource(R.string.core_banner_console_title),
                pluralStringResource(R.plurals.core_banner_console_body, 2, 2),
                actions = listOf(BannerAction(stringResource(R.string.core_banner_download)) {}),
            )
        }
        shot("core-banner", "ShelfCoreBanner", src, state = "updates") {
            CoreBannerFace(
                stringResource(R.string.core_banner_updates_title),
                pluralStringResource(R.plurals.core_banner_updates_size, 3, 3, "18.6 MB"),
                actions = listOf(
                    BannerAction(stringResource(R.string.settings_updates_not_now)) {},
                    BannerAction(stringResource(R.string.core_banner_update_all)) {},
                ),
            )
        }
        shot("core-banner", "ShelfCoreBanner", src, state = "running") {
            CoreBannerFace(
                stringResource(R.string.settings_setup_pill_running, 2, 5),
                stringResource(R.string.settings_setup_downloading, "mGBA"),
                progress = 2 / 5f,
            )
        }
        shot("core-banner", "ShelfCoreBanner", src, state = "failed") {
            CoreBannerFace(
                stringResource(R.string.data_setup_no_internet),
                stringResource(R.string.settings_setup_resume_note),
                failed = true,
                actions = listOf(BannerAction(stringResource(R.string.settings_setup_retry)) {}),
            )
        }
    }.run()
}
