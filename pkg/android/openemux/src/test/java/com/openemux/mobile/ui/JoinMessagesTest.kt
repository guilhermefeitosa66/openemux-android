package com.openemux.mobile.ui

import com.openemux.mobile.data.Console
import com.openemux.mobile.netplay.ChannelError
import com.openemux.mobile.netplay.EndReason
import com.openemux.mobile.netplay.HostInfo
import com.openemux.mobile.netplay.PreflightResult
import com.openemux.mobile.data.Rom
import com.retroarch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** What joining a game says when it cannot, and how a game together's end reads (issue 1076). */
class JoinMessagesTest {
    private val info = HostInfo("Contra", "FC", "a".repeat(64), 1, "fceumm", "FCEUmm", "v2.0", 55435)

    @Test
    fun `every first-contact failure has its own message`() {
        assertEquals(JoinProblem(R.string.netplay_err_unreachable_title, R.string.netplay_err_unreachable, listOf("10.0.0.2")), joinProblem(ChannelError.UNREACHABLE, "10.0.0.2"))
        assertEquals(R.string.netplay_err_not_hosting, joinProblem(ChannelError.NOT_HOSTING, "h").body)
        assertEquals(R.string.netplay_err_bad_code, joinProblem(ChannelError.BAD_CODE, "h").body)
        assertEquals(R.string.netplay_err_busy, joinProblem(ChannelError.BUSY, "h").body)
        assertEquals(R.string.netplay_err_not_openemux, joinProblem(ChannelError.NOT_OPENEMUX, "h").body)
    }

    @Test
    fun `every check result but ready has its own message`() {
        assertNull(joinProblem(PreflightResult.Ready(Rom("k", Console.FC, File("x"), "Contra"), Console.FC.cores.first(), info)))
        assertEquals(listOf("Contra"), joinProblem(PreflightResult.NotAllowed(info))!!.args)
        assertEquals(listOf("Contra", Console.FC.displayName), joinProblem(PreflightResult.NoGame(info))!!.args)
        assertEquals(listOf("Contra", "ZZ"), joinProblem(PreflightResult.NoGame(info.copy(console = "ZZ")))!!.args)
        assertEquals(listOf("FCEUmm"), joinProblem(PreflightResult.OtherCore(info))!!.args)
        assertEquals(listOf("FCEUmm", "v2.0", "v1.9"), joinProblem(PreflightResult.OtherVersion(info, "v1.9"))!!.args)
    }

    @Test
    fun `joining from another game names the host's game, its console and the game picked`() {
        val picked = Rom("k", Console.FC, File("x"), "Mario")
        assertEquals(
            JoinProblem(R.string.netplay_err_other_game_title, R.string.netplay_err_other_game, listOf("Contra", Console.FC.displayName, "Mario")),
            joinProblem(PreflightResult.OtherGame(info, picked)),
        )
        // Another dump with the same title: the file's name tells the two apart.
        val dump = Rom("k", Console.FC, File("Contra (Rev 1).nes"), "Contra")
        assertEquals(listOf("Contra", Console.FC.displayName, "Contra (Rev 1).nes"), joinProblem(PreflightResult.OtherGame(info, dump))!!.args)
    }

    @Test
    fun `every end reason has a title and a body`() {
        assertEquals(EndReason.entries.size, EndReason.entries.map(::netplayEndTitle).toSet().size)
        assertEquals(R.string.netplay_end_body, netplayEndBody(EndReason.LEFT))
        assertEquals(R.string.netplay_end_body, netplayEndBody(EndReason.BACKGROUND))
        assertEquals(R.string.netplay_end_lost_body, netplayEndBody(EndReason.LOST))
        assertEquals(R.string.netplay_end_connect_failed_body, netplayEndBody(EndReason.CONNECT_FAILED))
        assertEquals(R.string.netplay_end_self_background_body, netplayEndBody(EndReason.SELF_BACKGROUND))
        assertEquals(R.string.netplay_end_host_failed_body, netplayEndBody(EndReason.HOST_FAILED))
        // A code the host's engine refused reads as the join screen's own wrong-code message (issue 1103).
        assertEquals(R.string.netplay_err_bad_code_title, netplayEndTitle(EndReason.WRONG_CODE))
        assertEquals(R.string.netplay_err_bad_code, netplayEndBody(EndReason.WRONG_CODE))
    }
}
