package com.adshield.app.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OndwaveVoiceCommandEngineTest {

    @Test
    fun `parses flow master, builder, and macro commands locally`() {
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetFlowsMaster(false), OndwaveVoiceCommandEngine.parseCommand("Pause all flows"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetFlowsMaster(true), OndwaveVoiceCommandEngine.parseCommand("resume"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.OpenCreateFlow, OndwaveVoiceCommandEngine.parseCommand("create a flow"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.StartMacroRecord, OndwaveVoiceCommandEngine.parseCommand("record a macro"))
        val runMac = OndwaveVoiceCommandEngine.parseCommand("run attendance") as OndwaveVoiceCommandEngine.VoiceIntent.RunMacro
        assertEquals("attendance", runMac.macroQuery)
    }

    @Test
    fun `chains multi-step browser automations locally without calling AI`() {
        val plan = OndwaveVoiceCommandEngine.planCommands("open youtube, set speed 1.5x, and hide shorts")
        assertEquals(3, plan.steps.size)
        assertTrue(plan.steps[0] is OndwaveVoiceCommandEngine.VoiceIntent.OpenUrl)
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetVideoSpeed(1.5), plan.steps[1])
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.HideShortForm, plan.steps[2])
    }

    @Test
    fun `compiles spoken rules straight into saved Flow rules`() {
        val compiled = OndwaveVoiceCommandEngine.parseCommand(
            "whenever I open youtube set speed 1.5x and hide shorts"
        ) as OndwaveVoiceCommandEngine.VoiceIntent.CompileFlow
        assertEquals("youtube.com", compiled.rule.domainPattern)
        assertEquals(OndwaveFlowEngine.FlowTrigger.ON_PAGE_LOAD, compiled.rule.trigger)
        assertTrue(OndwaveFlowEngine.FlowActionType.SET_SPEED_150 in compiled.rule.actions)
        assertTrue(OndwaveFlowEngine.FlowActionType.HIDE_SHORT_FORM in compiled.rule.actions)

        val exitRule = OndwaveVoiceCommandEngine.parseCommand(
            "when I close reddit clear cookies"
        ) as OndwaveVoiceCommandEngine.VoiceIntent.CompileFlow
        assertEquals(OndwaveFlowEngine.FlowTrigger.ON_TAB_CLOSE, exitRule.rule.trigger)
        assertTrue(OndwaveFlowEngine.FlowActionType.BURN_SITE_DATA in exitRule.rule.actions)
    }

    @Test
    fun `parses DOM, media, navigation, and site search actions`() {
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.ScrollPage(OndwaveVoiceCommandEngine.ScrollDirection.BOTTOM),
            OndwaveVoiceCommandEngine.parseCommand("scroll to bottom")
        )
        val click = OndwaveVoiceCommandEngine.parseCommand("click sign in") as OndwaveVoiceCommandEngine.VoiceIntent.ClickElement
        assertEquals("sign in", click.targetLabel)
        val search = OndwaveVoiceCommandEngine.parseCommand("search youtube for lo-fi music") as OndwaveVoiceCommandEngine.VoiceIntent.SearchWeb
        assertEquals("YouTube", search.site)
        assertTrue(search.url.contains("search_query=lo-fi"))
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SeekVideo(30), OndwaveVoiceCommandEngine.parseCommand("skip 30 seconds"))
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.ExtractFromPage(OndwaveVoiceCommandEngine.ExtractKind.PRICES),
            OndwaveVoiceCommandEngine.parseCommand("extract prices")
        )
    }

    @Test
    fun `never silently hijacks unrecognized commands into Oryn AI`() {
        val unmatched = OndwaveVoiceCommandEngine.parseCommand("do something totally random")
        assertTrue(unmatched is OndwaveVoiceCommandEngine.VoiceIntent.Unmatched)

        val explicitAsk = OndwaveVoiceCommandEngine.parseCommand("ask who won the 2026 final")
        assertTrue(explicitAsk is OndwaveVoiceCommandEngine.VoiceIntent.AskOryn)
    }

    @Test
    fun `switches search engines, searches active site, types, and manages tabs`() {
        val sw = OndwaveVoiceCommandEngine.parseCommand("switch to duckduckgo") as OndwaveVoiceCommandEngine.VoiceIntent.SwitchSearchEngine
        assertEquals("DUCKDUCKGO", sw.engineKey)
        assertEquals("DuckDuckGo", sw.displayName)

        val here = OndwaveVoiceCommandEngine.parseCommand("search laptops on this page") as OndwaveVoiceCommandEngine.VoiceIntent.SearchCurrentSite
        assertEquals("laptops", here.query)

        val typed = OndwaveVoiceCommandEngine.parseCommand("write hello world") as OndwaveVoiceCommandEngine.VoiceIntent.TypeIntoElement
        assertEquals("hello world", typed.value)

        val tab = OndwaveVoiceCommandEngine.parseCommand("switch to tab 3") as OndwaveVoiceCommandEngine.VoiceIntent.SwitchToTab
        assertEquals(2, tab.tabIndex)

        val wake = OndwaveVoiceCommandEngine.parseCommand("hey flows, open swiggy") as OndwaveVoiceCommandEngine.VoiceIntent.OpenUrl
        assertEquals("https://www.swiggy.com", wake.url)

        val ytSuffix = OndwaveVoiceCommandEngine.parseCommand("search coldplay on youtube") as OndwaveVoiceCommandEngine.VoiceIntent.SearchWeb
        assertEquals("YouTube", ytSuffix.site)
    }

    @Test
    fun `understands conversational phrasing, typos, and multilingual commands`() {
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.SetDarkTheme(true),
            OndwaveVoiceCommandEngine.parseCommand("mind making the page darker for my eyes?")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.AdjustVolume(-20),
            OndwaveVoiceCommandEngine.parseCommand("my ears hurt lower the sound a bit")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.HideShortForm,
            OndwaveVoiceCommandEngine.parseCommand("could you get rid of those annoying shorts")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.OpenFeature(OndwaveVoiceCommandEngine.BrowserFeature.CLEAR_HISTORY, "Clear history"),
            OndwaveVoiceCommandEngine.parseCommand("please wipe my browsing history")
        )
        val fuzzyYt = OndwaveVoiceCommandEngine.parseCommand("open yutube") as OndwaveVoiceCommandEngine.VoiceIntent.OpenUrl
        assertEquals("https://m.youtube.com", fuzzyYt.url)
        val hindiYt = OndwaveVoiceCommandEngine.parseCommand("youtube kholo") as OndwaveVoiceCommandEngine.VoiceIntent.OpenUrl
        assertEquals("https://m.youtube.com", hindiYt.url)
        val spanishDark = OndwaveVoiceCommandEngine.parseCommand("modo oscuro")
        assertEquals(OndwaveVoiceCommandEngine.VoiceIntent.SetDarkTheme(true), spanishDark)
        assertTrue(OndwaveVoiceCommandEngine.parseCommand("why is the sky blue") is OndwaveVoiceCommandEngine.VoiceIntent.Unmatched)
    }

    @Test
    fun `matches natural home page requests and auto-scroll controls`() {
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.Navigate(OndwaveVoiceCommandEngine.NavCommand.HOME),
            OndwaveVoiceCommandEngine.parseCommand("take me to home page")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.Navigate(OndwaveVoiceCommandEngine.NavCommand.HOME),
            OndwaveVoiceCommandEngine.parseCommand("please go to our browser home page")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.Navigate(OndwaveVoiceCommandEngine.NavCommand.HOME),
            OndwaveVoiceCommandEngine.parseCommand("take me home")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.StartAutoScroll(OndwaveVoiceCommandEngine.ScrollDirection.DOWN),
            OndwaveVoiceCommandEngine.parseCommand("keep scrolling")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.StopAutoScroll,
            OndwaveVoiceCommandEngine.parseCommand("stop scrolling")
        )
    }

    @Test
    fun `fuses open site and search into one atomic site search step`() {
        val igPlan = OndwaveVoiceCommandEngine.planCommands("open instagram and search for music reels")
        assertEquals(1, igPlan.steps.size)
        val igSearch = igPlan.steps[0] as OndwaveVoiceCommandEngine.VoiceIntent.SearchWeb
        assertEquals("Instagram", igSearch.site)
        assertTrue(igSearch.url.contains("instagram.com/explore/search/keyword/?q=music+reels"))

        val ytPlan = OndwaveVoiceCommandEngine.planCommands("open youtube and search for breaking bad")
        assertEquals(1, ytPlan.steps.size)
        val ytSearch = ytPlan.steps[0] as OndwaveVoiceCommandEngine.VoiceIntent.SearchWeb
        assertEquals("YouTube", ytSearch.site)
        assertTrue(ytSearch.url.contains("search_query=breaking+bad"))
    }

    @Test
    fun `matches natural phrases for built-in ondwave features instead of searching google`() {
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.OpenFeature(OndwaveVoiceCommandEngine.BrowserFeature.NEWS_BRIEF, "Opening News Brief"),
            OndwaveVoiceCommandEngine.parseCommand("open our news brief")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.OpenFeature(OndwaveVoiceCommandEngine.BrowserFeature.NEWS_BRIEF, "Opening News Brief"),
            OndwaveVoiceCommandEngine.parseCommand("show me today's headlines")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.OpenFeature(OndwaveVoiceCommandEngine.BrowserFeature.DOWNLOADS, "Opening Downloads"),
            OndwaveVoiceCommandEngine.parseCommand("show me my downloads page")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.OpenFeature(OndwaveVoiceCommandEngine.BrowserFeature.SPORTS, "Opening Live Sports"),
            OndwaveVoiceCommandEngine.parseCommand("check our live scores")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.OpenFeature(OndwaveVoiceCommandEngine.BrowserFeature.FLOWS_SETTINGS, "Opening Flows Settings"),
            OndwaveVoiceCommandEngine.parseCommand("open the voice settings please")
        )
        assertEquals(
            OndwaveVoiceCommandEngine.VoiceIntent.OpenFeature(OndwaveVoiceCommandEngine.BrowserFeature.BOOKMARKS, "Opening Bookmarks"),
            OndwaveVoiceCommandEngine.parseCommand("pull up my saved pages")
        )
        val gNews = OndwaveVoiceCommandEngine.parseCommand("open google news") as OndwaveVoiceCommandEngine.VoiceIntent.OpenUrl
        assertTrue(gNews.url.contains("news.google.com"))
    }
}
