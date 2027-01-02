package ceo.villa.matty

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The channel list, a channel's pages and the server's events are joined up: what asks first asks, and what is saved is saved. */
class SidebarWiringTest {
    private val main = generateSequence(File("").absoluteFile) { it.parentFile }
        .map { File(it, "app/src/main/java/ceo/villa/matty") }.first { it.isDirectory }
    private fun source(path: String) = File(main, path).readText()

    private val sidebar = source("ui/home/Sidebar.kt")
    private val sheets = source("ui/home/SidebarSheets.kt")
    private val info = source("ui/home/ChannelScreens.kt")
    private val manage = source("ui/home/ManageChannelScreen.kt")
    private val people = source("ui/home/ChannelPeopleScreens.kt")
    private val repo = source("data/repo/ChatRepository.kt")
    private val nav = source("ui/Navigator.kt")
    private val root = source("ui/MattyRoot.kt")

    @Test fun leavingArchivingAndTheRestAskFirst() {
        // The only way out of a channel is the dialog, and it is the only place that leaves.
        val all = File(main, "ui").walk().filter { it.extension == "kt" }.map { it.readText() }.toList()
        assertEquals(1, all.sumOf { Regex("""\.leaveChannel\(""").findAll(it).count() })
        assertTrue(sheets.substringAfter("fun LeaveChannelDialog(").substringBefore("\n}").let { "ConfirmDialog(" in it && it.indexOf("ConfirmDialog(") < it.indexOf("repo.leaveChannel(") })
        assertTrue("if (leaving) LeaveChannelDialog(nav, ch)" in info)
        assertTrue(manage.substringAfter("ManageStep.Archive -> ").startsWith("ConfirmDialog("))
        assertTrue(manage.substringAfter("private fun PrivacyDialog(").let { it.indexOf("ConfirmDialog(") < it.indexOf("repo.setChannelPrivate(") })
        assertTrue(people.substringAfter("MemberStep.Remove -> ").startsWith("ConfirmDialog("))
        assertTrue(people.substringAfter("MemberStep.Role -> {").substringBefore("setChannelAdmin").contains("ConfirmDialog("))
        assertTrue(sheets.substringAfter("CategoryStep.Delete -> ").startsWith("ConfirmDialog("))
    }

    @Test fun aFoldIsSavedAndAnyHeaderCanBeHeld() {
        assertTrue("val isCollapsed = folds[cat.id] ?: cat.collapsed" in sidebar)
        assertTrue("if (known) repo.sidebar.fold(teamId, cat.id, !isCollapsed)" in sidebar)
        assertTrue("onHold = if (known) ({ categoryHeld = cat.id }) else null" in sidebar)
        assertTrue("a person's row is a person's", "if (ch.isDmOrGm) DmRow(nav, ch, crt, small = true, onHold = hold) else ChannelRow(nav, ch, crt, hold)" in sidebar)
        assertTrue("onLongClickLabel = \"More options\"" in sidebar)
    }

    @Test fun findingChannelsAndEditingCategoriesHaveOnePlaceEach() {
        // Both were rows at the end of the channel list, and the first opened the very page that is on the rail.
        assertEquals(1, Regex("""RailPage\.Discover\)""").findAll(sidebar).count())
        assertEquals(1, Regex("""Route\.Categories\(""").findAll(sidebar).count())
        assertTrue("where there are none, nothing offers to edit them", "if (listed) PillIconButton(Icons.Outlined.Tune, \"Edit categories\"" in sidebar)
        // The button, its page and what sends people there say the same name.
        assertTrue("Icon(Icons.Outlined.Explore, \"Discover\"" in sidebar)
        assertTrue("FloatingTopBar(\"Discover\"" in info)
        assertTrue("from Discover" in sheets.substringAfter("LEAVE_PUBLIC = ").substringBefore("\n"))
    }

    @Test fun aCategoryIsOfferedTheSortingsItCanHave() {
        assertTrue("cat.sortings.forEach { s ->" in sheets)
        assertFalse("CategorySorting.entries" in sheets)
    }

    @Test fun reorderingHasAWayWithoutDragging() {
        assertTrue("\"Move up\"" in sheets && "\"Move down\"" in sheets)
        val list = source("ui/components/ReorderList.kt")
        assertTrue("CustomAccessibilityAction(\"Move up\")" in list && "CustomAccessibilityAction(\"Move down\")" in list)
    }

    @Test fun theCategoriesFollowTheServersEvents() {
        val event = repo.substringAfter("\"sidebar_category_created\", \"sidebar_category_updated\", \"sidebar_category_deleted\", \"sidebar_category_order_updated\" ->").substringBefore("// What roles")
        assertTrue("sidebar.refresh(tid)" in event)
        assertTrue("\"role_updated\", \"memberrole_updated\", \"channel_scheme_updated\" -> channelRights.forget()" in repo)
        // Whatever reads the categories goes through the one that knows which answer is the later.
        assertEquals(0, Regex("""categories\.(update|value =)""").findAll(repo).count())
        assertTrue("sidebar.show(teamId, cats.await())" in repo)
    }

    @Test fun everyPageOfAChannelIsReachedAndClosesWithIt() {
        for (r in listOf("ManageChannel", "AddPeople", "ChannelMembers", "Categories", "ArrangeCategory", "AddToCategory", "Teams")) {
            assertTrue(r, "data class $r(" in nav)
            assertTrue(r, "is Route.$r -> ceo.villa.matty.ui.home." in root)
        }
        for (r in listOf("ChannelInfo", "Pinned", "ManageChannel", "AddPeople", "ChannelMembers")) assertTrue(r, "is Route.$r -> r.channelId == channelId" in nav)
        for (page in listOf("fun ManageChannelScreen(", "fun AddPeopleScreen(", "fun ChannelMembersScreen(")) {
            assertTrue(page, "CloseWhenGone(nav, channelId)" in (manage + people).substringAfter(page).substringBefore("\n}"))
        }
        assertTrue("CloseWhenGone(nav, channelId)" in info)
    }

    @Test fun anInvitationOpensAPageAndJoinsNothingByItself() {
        assertTrue("if (inviteInLink(target, repo.client.origin) != null) { push(Route.Teams(target)); return }" in nav)
        assertFalse("joinTeam(" in nav)
    }

    @Test fun nothingAPersonReadsHasALongDash() {
        for (f in listOf("ui/home/SidebarSheets.kt", "ui/home/CategoriesScreen.kt", "ui/home/ManageChannelScreen.kt", "ui/home/ChannelPeopleScreens.kt", "ui/home/TeamsScreen.kt",
            "ui/components/PageParts.kt", "ui/components/PagedLoad.kt", "ui/components/ReorderList.kt", "data/repo/SidebarCategories.kt", "data/repo/SidebarEdits.kt", "data/repo/ChannelRights.kt", "data/api/MattermostChannels.kt")) {
            assertFalse(f, '\u2014' in source(f))
        }
    }
}
