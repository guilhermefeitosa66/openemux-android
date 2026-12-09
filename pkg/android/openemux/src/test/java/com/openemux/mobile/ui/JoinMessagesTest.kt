package com.openemux.mobile.ui

import com.openemux.mobile.data.Console
import com.openemux.mobile.data.Rom
import com.openemux.mobile.game.joinerMessage
import com.openemux.mobile.netplay.CheckError
import com.openemux.mobile.netplay.EndReason
import com.openemux.mobile.netplay.InviteException
import com.openemux.mobile.netplay.JoinStatus
import com.openemux.mobile.netplay.JoinerReport
import com.openemux.mobile.netplay.Offer
import com.openemux.mobile.netplay.Verdict
import com.retroarch.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** What joining a game says when it cannot, how a game together's end reads, and what the host is told (issues 1076 and 1285). */
class JoinMessagesTest {
    private val offer = Offer("Contra", "FC", "a".repeat(64), 1, "fceumm_libretro.so", "FCEUmm", "v2.0", "pc")
    private val core = Console.FC.cores.first { it.id == "fceumm" }

    @Test
    fun `every check that cannot finish has its own message`() {
        assertEquals(JoinProblem(R.string.netplay_err_unreachable_title, R.string.netplay_err_unreachable, listOf("10.0.0.2")), joinProblem(CheckError.UNREACHABLE, "10.0.0.2"))
        assertEquals(R.string.netplay_err_not_hosting, joinProblem(CheckError.NOT_HOSTING, "h").body)
        assertEquals(R.string.netplay_err_bad_code, joinProblem(CheckError.WRONG_CODE, "h").body)
        assertEquals(R.string.netplay_err_host_failed, joinProblem(CheckError.HOST_FAILED, "h").body)
        assertEquals(R.string.netplay_err_not_openemux, joinProblem(CheckError.PROTOCOL_ERROR, "h").body)
        // Over the internet (issue 1278).
        assertEquals(JoinProblem(R.string.netplay_err_relay_title, R.string.netplay_err_relay), joinProblem(CheckError.RELAY_UNREACHABLE, ""))
        assertEquals(R.string.netplay_err_invite_used, joinProblem(CheckError.INVITE_USED, "").body)
        assertEquals(R.string.netplay_err_invite_invalid, joinProblem(CheckError.INVITE_INVALID, "").body)
        assertEquals(R.string.netplay_err_invite_version, joinProblem(CheckError.INVITE_VERSION, "").body)
    }

    @Test
    fun `an invite that cannot be read says whether it is newer`() {
        assertEquals(R.string.netplay_err_invite_version, inviteProblem(InviteException(InviteException.Reason.VERSION)).body)
        assertEquals(R.string.netplay_err_invite_invalid, inviteProblem(InviteException(InviteException.Reason.INVALID)).body)
    }

    @Test
    fun `every relay region has a name, an unknown one none`() {
        assertEquals(R.string.netplay_region_nyc, regionName("nyc"))
        assertEquals(R.string.netplay_region_madrid, regionName("madrid"))
        assertEquals(R.string.netplay_region_saopaulo, regionName("saopaulo"))
        assertEquals(R.string.netplay_region_singapore, regionName("singapore"))
        assertNull(regionName("paris"))
    }

    @Test
    fun `a host whose game this phone cannot join says why`() {
        assertNull(joinProblem(Verdict(JoinStatus.READY), offer, null))
        assertEquals(
            JoinProblem(R.string.netplay_err_no_game_title, R.string.netplay_err_missing_game, listOf("Contra", Console.FC.displayName)),
            joinProblem(Verdict(JoinStatus.MISSING_GAME), offer, null),
        )
        // An alias reads as the console; an unknown id as itself.
        assertEquals(listOf("Contra", Console.SFC.displayName), joinProblem(Verdict(JoinStatus.MISSING_GAME), offer.copy(console = "SNES"), null)!!.args)
        assertEquals(listOf("Contra", "ZZ"), joinProblem(Verdict(JoinStatus.MISSING_GAME), offer.copy(console = "ZZ"), null)!!.args)
        assertEquals(
            JoinProblem(R.string.netplay_err_different_game_title, R.string.netplay_err_no_game, listOf("Contra", Console.FC.displayName)),
            joinProblem(Verdict(JoinStatus.DIFFERENT_GAME), offer, null),
        )
        assertEquals(
            JoinProblem(R.string.netplay_err_not_allowed_title, R.string.netplay_err_not_allowed, listOf("Contra")),
            joinProblem(Verdict(JoinStatus.CORE_MISSING), offer, null),
        )
        assertEquals(
            JoinProblem(R.string.netplay_err_other_core_title, R.string.netplay_err_other_core, listOf("FCEUmm")),
            joinProblem(Verdict(JoinStatus.CORE_MISSING, core = core), offer, null),
        )
        // A core with no .info name is named by its file.
        assertEquals(listOf("fceumm_libretro"), joinProblem(Verdict(JoinStatus.CORE_MISSING, core = core), offer.copy(coreName = ""), null)!!.args)
        assertEquals(listOf("FCEUmm", "v2.0", "v1.9"), joinProblem(Verdict(JoinStatus.CORE_VERSION, core = core, mine = "v1.9"), offer, null)!!.args)
    }

    @Test
    fun `joining from another game names the host's game, its console and the game picked`() {
        val picked = Rom("k", Console.FC, File("x"), "Mario")
        assertEquals(
            JoinProblem(R.string.netplay_err_other_game_title, R.string.netplay_err_other_game, listOf("Contra", Console.FC.displayName, "Mario")),
            joinProblem(Verdict(JoinStatus.OTHER_GAME), offer, picked),
        )
        // Another dump with the same title: the file's name tells the two apart.
        val dump = Rom("k", Console.FC, File("Contra (Rev 1).nes"), "Contra")
        assertEquals(listOf("Contra", Console.FC.displayName, "Contra (Rev 1).nes"), joinProblem(Verdict(JoinStatus.OTHER_GAME), offer, dump)!!.args)
        assertEquals("", joinProblem(Verdict(JoinStatus.OTHER_GAME), offer, null)!!.args[2])
    }

    @Test
    fun `every end reason has a title and a body`() {
        assertEquals(EndReason.entries.size, EndReason.entries.map(::netplayEndTitle).toSet().size)
        assertEquals(R.string.netplay_end_body, netplayEndBody(EndReason.LEFT))
        assertEquals(R.string.netplay_end_lost_body, netplayEndBody(EndReason.LOST))
        assertEquals(R.string.netplay_end_connect_failed_body, netplayEndBody(EndReason.CONNECT_FAILED))
        assertEquals(R.string.netplay_end_self_background_body, netplayEndBody(EndReason.SELF_BACKGROUND))
        assertEquals(R.string.netplay_end_host_failed_body, netplayEndBody(EndReason.HOST_FAILED))
        assertEquals(R.string.netplay_end_intruder, netplayEndTitle(EndReason.INTRUDER))
        assertEquals(R.string.netplay_end_intruder_body, netplayEndBody(EndReason.INTRUDER))
    }

    @Test
    fun `the host's panel says what each joiner was told`() {
        val messages = JoinStatus.entries.map { joinerMessage(JoinerReport.Status(it, "Ana"), "Snes9x") }
        assertEquals(JoinStatus.entries.size, messages.map { it.first }.toSet().size)
        messages.forEach { assertEquals(listOf("Ana", "Snes9x"), it.second) }
        assertEquals(R.string.netplay_joiner_ready, messages.first().first)
        assertEquals(R.string.netplay_joiner_protocol to emptyList<String>(), joinerMessage(JoinerReport.OtherVersion, "Snes9x"))
    }
}
