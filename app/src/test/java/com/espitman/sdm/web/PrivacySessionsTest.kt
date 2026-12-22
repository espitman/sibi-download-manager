package com.espitman.sdm.web

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class PrivacySessionsTest {
    @Test fun activityAndRevocationsAcrossBrowsers() {
        var time=1000L
        val access=WebAccess { time }
        val router=WebRouter(access,{"Phone"},{null}) { _,_-> error("Unexpected command") }
        fun session(name:String) = access.pair(access.regenerateCode().value,name,"host")
        fun request(token:String, target:String?=null) = router.handle(LanHttpServer.Request(
            if(target==null) "GET" else "POST", if(target==null) "/api/browsers" else "/api/revoke",
            mapOf("authorization" to "Bearer $token","content-type" to "application/json"),
            target?.let { JSONObject().put("id",it).toString().toByteArray() } ?: byteArrayOf(),"host"))
        val a=session("Chrome")
        val b=session("Firefox")
        time+=120_000
        assertEquals(200,request(a).status)
        val firefox=access.browsers.value.single { it.browser=="Firefox" }
        assertEquals("2 min ago",firefox.activityLabel(time))
        assertEquals("Active now",access.browsers.value.first().activityLabel(time))
        assertEquals(200,request(a,firefox.id).status)
        assertEquals(401,request(b).status)
        val c=session("Other")
        assertEquals(200,request(a,"all").status)
        assertEquals(401,request(a).status)
        assertEquals(401,request(c).status)
    }

    @Test fun oldSessionsDoNotPretendApprovalWasLastAccess() {
        val old = WebAccess.Browser("old","Chrome","host",100L,lastAccess=0L)
        assertEquals("Approved · no recent activity",old.activityLabel(1_000_000L))
    }

    @Test fun appLockBlocksOnlyNewApprovals() {
        val access=WebAccess()
        val known=access.pair(access.regenerateCode().value,"Existing","host")
        val request=access.request("New","host").first
        val code=access.regenerateCode().value
        access.canApprove={false}
        assertFalse(access.approve(request.id))
        assertThrows(AccessDenied::class.java) { access.pair(code,"New","host") }
        assertEquals("Existing",access.authorize(known).browser)
        access.canApprove={true}
        assertTrue(access.approve(request.id))
    }
}
