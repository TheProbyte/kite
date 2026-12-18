package com.theprobyte.browser

import org.junit.Assert.assertEquals
import org.junit.Test

class DownloadNamesTest {
    private val types = mapOf("apk" to "application/vnd.android.package-archive", "pdf" to "application/pdf",
        "zip" to "application/zip", "jpg" to "image/jpeg", "php" to "application/x-httpd-php", "txt" to "text/plain",
        "html" to "text/html")
    private val endings = types.entries.associate { (k, v) -> v to k } + ("text/html" to "html")
    private fun of(url: String, d: String?, m: String?) = DownloadNames.of(url, d, m, { types[it] }, { endings[it] })

    @Test fun anAppFromGitHubStaysAnApp() {
        // GitHub's release download: an address that says nothing, the name in the header, sent as plain bytes.
        val r = of("https://objects.githubusercontent.com/github-production-release-asset-2e65be/1486/ba92d418?X-Amz-Date=1",
            "attachment; filename=Yarn-0.1.12.apk", "application/octet-stream")
        assertEquals("Yarn-0.1.12.apk" to "application/vnd.android.package-archive", r)
    }

    @Test fun theStoredFilesAddressNamesItWhenNothingElseDoes() {
        val r = of("https://objects.githubusercontent.com/github-production-release-asset-2e65be/1486/ba92d418?X-Amz-Date=1" +
            "&response-content-disposition=attachment%3B%20filename%3DYarn-0.1.12.apk&response-content-type=application%2Foctet-stream", null, "application/octet-stream")
        assertEquals("Yarn-0.1.12.apk" to "application/vnd.android.package-archive", r)
    }

    @Test fun anAppSentAsAZipIsStillAnApp() {
        assertEquals("Kite.apk" to "application/vnd.android.package-archive", of("https://x.example/Kite.apk", null, "application/zip"))
    }

    @Test fun theAddressNamesItWhenTheHeaderDoesnt() {
        assertEquals("Yarn-0.1.12.apk" to "application/vnd.android.package-archive",
            of("https://github.com/TheProbyte/yarn/releases/download/build-12/Yarn-0.1.12.apk", null, "application/octet-stream"))
    }

    @Test fun headerNamesWithCharacterSetsAndQuotes() {
        assertEquals("Café menu.pdf", of("https://x.example/get", "attachment; filename*=UTF-8''Caf%C3%A9%20menu.pdf", null).first)
        assertEquals("a; b.pdf", of("https://x.example/get", "attachment; filename=\"a; b.pdf\"", null).first)
        assertEquals("report.pdf", of("https://x.example/get", "inline; filename=\"fallback.pdf\"; filename*=UTF-8''report.pdf", null).first)
    }

    @Test fun aPagesEndingGivesWayToTheFilesType() {
        assertEquals("report.pdf" to "application/pdf", of("https://x.example/report.php?id=4", null, "application/pdf"))
    }

    @Test fun noEndingGetsTheTypesOwn() {
        assertEquals("statement.pdf" to "application/pdf", of("https://x.example/files/statement", null, "application/pdf"))
        assertEquals("blob" to "application/octet-stream", of("https://x.example/files/blob", null, "application/octet-stream"))
    }

    @Test fun aKnownEndingIsKeptWhatEverTheTypeSays() {
        assertEquals("notes.txt" to "text/plain", of("https://x.example/notes.txt", null, "text/plain; charset=utf-8"))
        assertEquals("photo.jpg" to "image/jpeg", of("https://x.example/photo.jpg", null, null))
    }

    @Test fun noFoldersOrOddCharactersInTheName() {
        assertEquals("evil.apk", of("https://x.example/x", "attachment; filename=\"../../evil.apk\"", null).first)
        assertEquals("a_b.zip", of("https://x.example/x", "attachment; filename=\"a:b.zip\"", null).first)
        assertEquals("download", of("https://x.example/", null, null).first)
    }
}
