package com.freewave.app.data.remote.spotify

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SpotifyParsersTest {

    @Test
    fun parsesHttpShareLinksAndSpotifyUris() {
        val pl = SpotifyParsers.parseSpotifyUrl("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M?si=abc123")
        assertNotNull(pl)
        assertEquals(SpotifyResourceKind.PLAYLIST, pl?.kind)
        assertEquals("37i9dQZF1DXcBWIGoYBM5M", pl?.id)

        val alb = SpotifyParsers.parseSpotifyUrl("https://open.spotify.com/intl-fr/embed/album/4aawyAB9vmqN3uQ7FjRGTy")
        assertEquals(SpotifyResourceKind.ALBUM, alb?.kind)
        assertEquals("4aawyAB9vmqN3uQ7FjRGTy", alb?.id)

        val trk = SpotifyParsers.parseSpotifyUrl("spotify:track:4cOdK2wGLETKBW3PvgPWqT")
        assertEquals(SpotifyResourceKind.TRACK, trk?.kind)
        assertEquals("4cOdK2wGLETKBW3PvgPWqT", trk?.id)

        assertNull(SpotifyParsers.parseSpotifyUrl("https://example.com/not-spotify"))
    }

    @Test
    fun parsesEmbedHtmlForPlaylistAlbumAndSingleTrack() {
        val playlistHtml = """
            <html><head></head><body>
            <script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"state":{"data":{"entity":{
              "type":"playlist","id":"pl_1","title":"Top\u00A0Hits",
              "coverArt":{"sources":[{"url":"https://i.scdn.co/small.jpg","width":64},{"url":"https://i.scdn.co/big.jpg","width":640}]},
              "trackList":[
                {"uri":"spotify:track:trk1","title":"Neon Lights","subtitle":"Artist A,\u00A0Artist B","duration":201000}
              ]
            }}}}}}
            </script></body></html>
        """.trimIndent()

        val plCol = SpotifyParsers.parseEmbedHtml(playlistHtml, SpotifyResourceKind.PLAYLIST, "pl_1")
        assertEquals("Top Hits", plCol.name)
        assertEquals("https://i.scdn.co/big.jpg", plCol.artworkUrl)
        assertEquals(1, plCol.tracks.size)
        assertEquals("trk1", plCol.tracks[0].spotifyId)
        assertEquals("Artist A, Artist B", plCol.tracks[0].artists)
        assertEquals(201_000L, plCol.tracks[0].durationMs)

        val trackHtml = """
            <script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"state":{"data":{"entity":{
              "type":"track","id":"4cOdK2wGLETKBW3PvgPWqT","name":"Never Gonna Give You Up",
              "artists":[{"name":"Rick Astley"}],"duration":213560,
              "visualIdentity":{"image":[{"url":"https://cdn/640.jpg","maxWidth":640}]}
            }}}}}}
            </script>
        """.trimIndent()

        val single = SpotifyParsers.parseEmbedHtml(trackHtml, SpotifyResourceKind.TRACK, "4cOdK2wGLETKBW3PvgPWqT")
        assertEquals(SpotifyResourceKind.TRACK, single.kind)
        assertEquals(1, single.tracks.size)
        assertEquals("Rick Astley", single.tracks[0].artists)
        assertEquals("https://cdn/640.jpg", single.tracks[0].artworkUrl)
    }

    @Test
    fun parsesExportifyCsvWithBomQuotesAndCommas() {
        val csv = "\uFEFFTrack URI,Track Name,Album Name,Artist Name(s),Duration (ms)\r\n" +
            "spotify:track:111,\"Hello, World\",\"Album \"\"Deluxe\"\"\",\"Artist 1, Artist 2\",245000\r\n" +
            "spotify:track:222,Simple Song,Single,Solo Artist,180000\r\n"

        val parsed = SpotifyParsers.parseCsvContent(csv, "my_liked.csv")
        assertEquals("my_liked", parsed.name)
        assertEquals(2, parsed.tracks.size)
        assertEquals("111", parsed.tracks[0].spotifyId)
        assertEquals("Hello, World", parsed.tracks[0].title)
        assertEquals("Album \"Deluxe\"", parsed.tracks[0].album)
        assertEquals("Artist 1, Artist 2", parsed.tracks[0].artists)
        assertEquals(245_000L, parsed.tracks[0].durationMs)
    }

    @Test
    fun parsesSpotifyGdprLibraryAndPlaylistsJson() {
        val libraryJson = """
        {
          "tracks": [
            { "artist": "Daft Punk", "album": "Random Access Memories", "track": "Instant Crush", "uri": "spotify:track:abc" }
          ]
        }
        """.trimIndent()
        val libCollections = SpotifyParsers.parseSpotifyJsonContent(libraryJson, "YourLibrary.json")
        assertEquals(1, libCollections.size)
        assertEquals("Spotify Liked Songs", libCollections[0].name)
        assertEquals("Instant Crush", libCollections[0].tracks[0].title)
        assertEquals("abc", libCollections[0].tracks[0].spotifyId)

        val playlistsJson = """
        {
          "playlists": [
            {
              "name": "Gym Mix",
              "items": [
                { "track": { "trackName": "Lose Yourself", "artistName": "Eminem", "albumName": "8 Mile", "trackUri": "spotify:track:xyz" } }
              ]
            }
          ]
        }
        """.trimIndent()
        val plCollections = SpotifyParsers.parseSpotifyJsonContent(playlistsJson, "Playlist1.json")
        assertEquals(1, plCollections.size)
        assertEquals("Gym Mix", plCollections[0].name)
        assertEquals("Eminem", plCollections[0].tracks[0].artists)
    }
}
