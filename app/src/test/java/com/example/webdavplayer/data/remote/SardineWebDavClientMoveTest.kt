package com.example.webdavplayer.data.remote

import org.junit.Assert.assertEquals
import org.junit.Test

/** Exercises the same production function used by SardineWebDavClient.Session.move. */
class SardineWebDavClientMoveTest {
    @Test fun filenameTakenFromSourceAndTargetIsDirectory() {
        assertEquals("/x/y/b.mp4", WebDavPath.moveDestination("/a/b.mp4", "/x/y"))
    }
    @Test fun moveToRootDirectory() {
        assertEquals("/b.mp4", WebDavPath.moveDestination("/a/b.mp4", "/"))
    }
    @Test fun preservesOriginalFileNameAndExtension() {
        assertEquals("/archive/2024/clip.MKV", WebDavPath.moveDestination("/videos/clip.MKV", "/archive/2024"))
    }
    @Test fun moveTargetIsEncodedByActualJoin() {
        val dest = WebDavPath.moveDestination("/a/A+B.mp4", "/x/y/")
        assertEquals("https://host/x/y/A%2BB.mp4", WebDavPath.join("https://host", dest))
    }
}
