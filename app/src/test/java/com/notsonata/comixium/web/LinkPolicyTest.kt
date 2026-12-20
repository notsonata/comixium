package com.notsonata.comixium.web

import org.junit.Assert.assertEquals
import org.junit.Test

class LinkPolicyTest {
    private val blocker = AdBlocker { null }.apply { load() }
    private fun d(url: String, gesture: Boolean = true, main: Boolean = true, signingIn: Boolean = false) =
        LinkPolicy.decide(url, gesture, main, blocker, signingIn)

    @Test fun sitePagesStayInApp() {
        assertEquals(LinkAction.Internal, d("https://comix.ws/title/abc"))
        assertEquals(LinkAction.Internal, d("https://comix.to/browse", gesture = false))
    }

    @Test fun tappedExternalLinksOpenInCustomTab() {
        assertEquals(LinkAction.External("https://anilist.co/manga/1"), d("https://anilist.co/manga/1"))
    }

    @Test fun untappedOrAdNavigationsAreBlocked() {
        assertEquals(LinkAction.Block, d("https://anilist.co/manga/1", gesture = false))
        assertEquals(LinkAction.Block, d("https://araplhn.org/4/abc"))
        assertEquals(LinkAction.Block, d("https://gotaku.to/?utm_source=comix_home"))
    }

    @Test fun otherSchemes() {
        assertEquals(LinkAction.System("mailto:x@y.z"), d("mailto:x@y.z"))
        assertEquals(LinkAction.Block, d("intent://x#Intent;end", gesture = false))
        assertEquals(LinkAction.Internal, d("about:blank", gesture = false))
        assertEquals(LinkAction.Internal, d("https://evil.com/frame", gesture = false, main = false))
    }

    // comix's Sync tab: Connect MangaBaka asks /api/v1/user/mangabaka/connect and sends the page to
    // the authorize URL it answers; MangaBaka comes back to comix's callback, which needs the login.
    private val mbAuthorize = "https://mangabaka.org/auth/oauth2/authorize?response_type=code&client_id=abc" +
        "&redirect_uri=https%3A%2F%2Fcomix.ws%2Fapi%2Fv1%2Fuser%2Fmangabaka%2Fcallback&scope=openid%20library.write&state=s"

    @Test fun signInsTheSiteStartsStayInTheWebView() {
        assertEquals(true, LinkPolicy.startsSignIn(mbAuthorize))
        // Even without a tap (the page goes there after comix answers).
        assertEquals(LinkAction.Internal, d(mbAuthorize, gesture = false))
        assertEquals(LinkAction.Internal, d("https://anilist.co/api/v2/oauth/authorize?client_id=1&redirect_uri=https://comix.to/api/v1/user/anilist/callback&response_type=code", gesture = false))
        // Back to a comix domain the app doesn't know yet.
        assertEquals(true, LinkPolicy.startsSignIn("https://mangabaka.org/auth/oauth2/authorize?client_id=c&redirect_uri=https%3A%2F%2Fcomix.example%2Fapi%2Fv1%2Fuser%2Fmangabaka%2Fcallback"))
        // With no redirect_uri: the trackers' authorize pages.
        assertEquals(true, LinkPolicy.startsSignIn("https://anilist.co/api/v2/oauth/authorize?client_id=1&response_type=code"))
        // The pages in between (MangaBaka's sign-in, Discord's) while it lasts.
        assertEquals(LinkAction.Internal, d("https://mangabaka.org/auth?sig=x", gesture = false, signingIn = true))
        assertEquals(LinkAction.Internal, d("https://discord.com/oauth2/authorize?client_id=2", gesture = false, signingIn = true))
    }

    @Test fun otherSignInsAndPagesDont() {
        // The app's own MangaBaka sign-in comes back to the app, not the site.
        assertEquals(false, LinkPolicy.startsSignIn("https://mangabaka.org/auth/oauth2/authorize?client_id=x&redirect_uri=com.notsonata.comixium%3A%2Foauth%2Fmangabaka"))
        assertEquals(false, LinkPolicy.startsSignIn("https://evil.com/oauth/authorize?redirect_uri=https%3A%2F%2Fevil.com%2Fcb"))
        // Only the trackers comix connects: an ad's redirect naming comix stays blocked.
        assertEquals(false, LinkPolicy.startsSignIn("https://ads.example/go?redirect_uri=https%3A%2F%2Fcomix.ws%2F"))
        assertEquals(LinkAction.Block, d("https://ads.example/go?redirect_uri=https%3A%2F%2Fcomix.ws%2F", gesture = false))
        assertEquals(false, LinkPolicy.startsSignIn("https://mangabaka.org/series/1"))
        assertEquals(false, LinkPolicy.startsSignIn("not a url"))
        assertEquals(LinkAction.External("https://mangabaka.org/series/1"), d("https://mangabaka.org/series/1"))
    }

    @Test fun googleSignInInsideItIsExplained() {
        assertEquals(LinkAction.GoogleInApp, d("https://accounts.google.com/o/oauth2/v2/auth?client_id=g", gesture = false, signingIn = true))
        // Outside a sign-in, Google's pages are just a link.
        assertEquals(LinkAction.External("https://accounts.google.com/"), d("https://accounts.google.com/"))
    }
}
