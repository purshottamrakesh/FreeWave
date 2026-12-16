package com.freewave.app.data.remote.ytm

import com.freewave.app.data.preferences.StreamingQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InnerTubeParsersTest {

    @Test
    fun parsesHomeFeedShelvesMoodsAndThumbnails() {
        val sampleJson = """
        {
          "contents": {
            "singleColumnBrowseResultsRenderer": {
              "tabs": [
                {
                  "tabRenderer": {
                    "content": {
                      "sectionListRenderer": {
                        "header": {
                          "chipCloudRenderer": {
                            "chips": [
                              {
                                "chipCloudChipRenderer": {
                                  "text": { "runs": [{ "text": "Energize" }] },
                                  "navigationEndpoint": {
                                    "browseEndpoint": { "browseId": "FEmusic_moods_and_genres_category", "params": "mood_1" }
                                  }
                                }
                              }
                            ]
                          }
                        },
                        "continuations": [
                          { "nextContinuationData": { "continuation": "home_cont_token" } }
                        ],
                        "contents": [
                          {
                            "musicCarouselShelfRenderer": {
                              "header": {
                                "musicCarouselShelfBasicHeaderRenderer": {
                                  "strapline": { "runs": [{ "text": "START RADIO FROM A SONG" }] },
                                  "title": { "runs": [{ "text": "Quick picks" }] }
                                }
                              },
                              "contents": [
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "playlistItemData": { "videoId": "vid_001" },
                                    "thumbnail": {
                                      "musicThumbnailRenderer": {
                                        "thumbnail": {
                                          "thumbnails": [
                                            { "url": "https://lh3.googleusercontent.com/art=w60-h60-l90-rj", "width": 60, "height": 60 }
                                          ]
                                        }
                                      }
                                    },
                                    "flexColumns": [
                                      {
                                        "musicResponsiveListItemFlexColumnRenderer": {
                                          "text": {
                                            "runs": [
                                              {
                                                "text": "Starlight Drive",
                                                "navigationEndpoint": {
                                                  "watchEndpoint": { "videoId": "vid_001", "playlistId": "RDAMVMvid_001" }
                                                }
                                              }
                                            ]
                                          }
                                        }
                                      },
                                      {
                                        "musicResponsiveListItemFlexColumnRenderer": {
                                          "text": {
                                            "runs": [
                                              {
                                                "text": "Synth Artist",
                                                "navigationEndpoint": {
                                                  "browseEndpoint": {
                                                    "browseId": "UC_ARTIST_1",
                                                    "browseEndpointContextSupportedConfigs": {
                                                      "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                                    }
                                                  }
                                                }
                                              },
                                              { "text": " • " },
                                              {
                                                "text": "Nightscapes",
                                                "navigationEndpoint": {
                                                  "browseEndpoint": {
                                                    "browseId": "MPREb_ALBUM_1",
                                                    "browseEndpointContextSupportedConfigs": {
                                                      "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                                    }
                                                  }
                                                }
                                              },
                                              { "text": " • " },
                                              { "text": "3:45" }
                                            ]
                                          }
                                        }
                                      }
                                    ]
                                  }
                                },
                                {
                                  "musicTwoRowItemRenderer": {
                                    "title": { "runs": [{ "text": "Deep Focus Album" }] },
                                    "subtitle": { "runs": [{ "text": "Album • LoFi" }] },
                                    "thumbnailRenderer": {
                                      "musicThumbnailRenderer": {
                                        "thumbnail": {
                                          "thumbnails": [
                                            { "url": "//yt3.googleusercontent.com/cover=w120-h120", "width": 120, "height": 120 }
                                          ]
                                        }
                                      }
                                    },
                                    "navigationEndpoint": {
                                      "browseEndpoint": {
                                        "browseId": "MPREb_FOCUS_2",
                                        "browseEndpointContextSupportedConfigs": {
                                          "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ALBUM" }
                                        }
                                      }
                                    }
                                  }
                                }
                              ]
                            }
                          }
                        ]
                      }
                    }
                  }
                }
              ]
            }
          }
        }
        """.trimIndent()

        val feed = InnerTubeParsers.parseHomeFeed(sampleJson)
        assertEquals(1, feed.moods.size)
        assertEquals("Energize", feed.moods[0].title)
        assertEquals("home_cont_token", feed.continuation)

        assertEquals(1, feed.sections.size)
        val section = feed.sections[0]
        assertEquals("Quick picks", section.title)
        assertEquals("START RADIO FROM A SONG", section.strapline)
        assertEquals(2, section.entries.size)

        val track = (section.entries[0] as YtmShelfEntry.Track).item
        assertEquals("vid_001", track.videoId)
        assertEquals("Starlight Drive", track.title)
        assertEquals("Synth Artist", track.artist)
        assertEquals("UC_ARTIST_1", track.artistBrowseId)
        assertEquals("Nightscapes", track.album)
        assertEquals("MPREb_ALBUM_1", track.albumBrowseId)
        assertEquals(225_000L, track.durationMs)
        assertEquals("RDAMVMvid_001", track.playlistId)
        assertEquals("https://lh3.googleusercontent.com/art=w544-h544-l90-rj", track.artworkUrl)

        val albumCard = section.entries[1] as YtmShelfEntry.Card
        assertEquals(YtmItemKind.ALBUM, albumCard.kind)
        assertEquals("MPREb_FOCUS_2", albumCard.browseId)
        assertEquals("https://yt3.googleusercontent.com/cover=w544-h544-l90-rj", albumCard.artworkUrl)
    }

    @Test
    fun parsesSearchTopResultCardsAndShelves() {
        val searchJson = """
        {
          "contents": {
            "tabbedSearchResultsRenderer": {
              "tabs": [
                {
                  "tabRenderer": {
                    "content": {
                      "sectionListRenderer": {
                        "contents": [
                          {
                            "musicCardShelfRenderer": {
                              "title": { "runs": [{ "text": "Midnight Anthem" }] },
                              "subtitle": { "runs": [{ "text": "Song • Neon Pulse • 4:10" }] },
                              "onTap": {
                                "watchEndpoint": { "videoId": "top_vid_1", "playlistId": "RDAMVMtop_vid_1" }
                              }
                            }
                          },
                          {
                            "musicShelfRenderer": {
                              "title": { "runs": [{ "text": "Artists" }] },
                              "continuations": [
                                { "nextContinuationData": { "continuation": "search_cont_2" } }
                              ],
                              "contents": [
                                {
                                  "musicResponsiveListItemRenderer": {
                                    "navigationEndpoint": {
                                      "browseEndpoint": {
                                        "browseId": "UC_NEON",
                                        "browseEndpointContextSupportedConfigs": {
                                          "browseEndpointContextMusicConfig": { "pageType": "MUSIC_PAGE_TYPE_ARTIST" }
                                        }
                                      }
                                    },
                                    "flexColumns": [
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Neon Pulse" }] } } },
                                      { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Artist • 1.2M monthly listeners" }] } } }
                                    ]
                                  }
                                }
                              ]
                            }
                          }
                        ]
                      }
                    }
                  }
                }
              ]
            }
          }
        }
        """.trimIndent()

        val results = InnerTubeParsers.parseSearchResults(searchJson, YtmSearchFilter.ALL)
        assertEquals(1, results.tracks.size)
        assertEquals("top_vid_1", results.tracks[0].videoId)
        assertEquals("Neon Pulse", results.tracks[0].artist)
        assertEquals(250_000L, results.tracks[0].durationMs)

        assertEquals(1, results.artists.size)
        assertEquals("UC_NEON", results.artists[0].browseId)
        assertEquals("Neon Pulse", results.artists[0].title)
        assertEquals("search_cont_2", results.continuation)
    }

    @Test
    fun parsesRadioQueueAndAlbumBrowseDetail() {
        val nextJson = """
        {
          "contents": {
            "singleColumnMusicWatchNextResultsRenderer": {
              "tabbedRenderer": {
                "watchNextTabbedResultsRenderer": {
                  "tabs": [
                    {
                      "tabRenderer": {
                        "content": {
                          "musicQueueRenderer": {
                            "content": {
                              "playlistPanelRenderer": {
                                "playlistId": "RDAMVM_seed",
                                "continuations": [
                                  { "nextRadioContinuationData": { "continuation": "radio_next_1" } }
                                ],
                                "contents": [
                                  {
                                    "playlistPanelVideoRenderer": {
                                      "videoId": "r_1",
                                      "title": { "runs": [{ "text": "Radio One" }] },
                                      "lengthText": { "simpleText": "2:30" },
                                      "longBylineText": {
                                        "runs": [
                                          { "text": "Band X", "navigationEndpoint": { "browseEndpoint": { "browseId": "UC_BAND_X" } } }
                                        ]
                                      }
                                    }
                                  },
                                  {
                                    "playlistPanelVideoWrapperRenderer": {
                                      "primaryRenderer": {
                                        "playlistPanelVideoRenderer": {
                                          "videoId": "r_2",
                                          "title": { "runs": [{ "text": "Radio Two" }] },
                                          "lengthText": { "simpleText": "3:00" },
                                          "shortBylineText": { "simpleText": "Solo Y" }
                                        }
                                      }
                                    }
                                  }
                                ]
                              }
                            }
                          }
                        }
                      }
                    }
                  ]
                }
              }
            }
          }
        }
        """.trimIndent()

        val radio = InnerTubeParsers.parseRadioQueue(nextJson)
        assertEquals("RDAMVM_seed", radio.playlistId)
        assertEquals("radio_next_1", radio.continuation)
        assertEquals(2, radio.tracks.size)
        assertEquals("r_1", radio.tracks[0].videoId)
        assertEquals("UC_BAND_X", radio.tracks[0].artistBrowseId)
        assertEquals(150_000L, radio.tracks[0].durationMs)
        assertEquals("Solo Y", radio.tracks[1].artist)

        val albumJson = """
        {
          "contents": {
            "twoColumnBrowseResultsRenderer": {
              "tabs": [
                {
                  "tabRenderer": {
                    "content": {
                      "sectionListRenderer": {
                        "contents": [
                          {
                            "musicResponsiveHeaderRenderer": {
                              "title": { "runs": [{ "text": "Solar Echoes" }] },
                              "subtitle": { "runs": [{ "text": "Album • 2026" }] }
                            }
                          }
                        ]
                      }
                    }
                  }
                }
              ],
              "secondaryContents": {
                "sectionListRenderer": {
                  "contents": [
                    {
                      "musicShelfRenderer": {
                        "contents": [
                          {
                            "musicResponsiveListItemRenderer": {
                              "playlistItemData": { "videoId": "alb_trk_1" },
                              "flexColumns": [
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Track Alpha" }] } } },
                                { "musicResponsiveListItemFlexColumnRenderer": { "text": { "runs": [{ "text": "Solar Band" }, { "text": " • " }, { "text": "1:02:03" }] } } }
                              ]
                            }
                          }
                        ]
                      }
                    }
                  ]
                }
              }
            }
          }
        }
        """.trimIndent()

        val detail = InnerTubeParsers.parseBrowseDetail("MPREb_SOLAR", albumJson)
        assertEquals(YtmItemKind.ALBUM, detail.kind)
        assertEquals("Solar Echoes", detail.title)
        assertEquals(1, detail.tracks.size)
        assertEquals("Solar Echoes", detail.tracks[0].album)
        assertEquals("MPREb_SOLAR", detail.tracks[0].albumBrowseId)
        assertEquals(3_723_000L, detail.tracks[0].durationMs)
    }

    @Test
    fun parsesPlayerCandidatesHandlesQualityCipherAndErrors() {
        val okPlayerJson = """
        {
          "playabilityStatus": { "status": "OK" },
          "playerConfig": { "audioConfig": { "loudnessDb": -11.5 } },
          "streamingData": {
            "adaptiveFormats": [
              { "itag": 140, "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"", "bitrate": 128000, "url": "https://cdn.example/140?expire=1890000000" },
              { "itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 160000, "url": "https://cdn.example/251?expire=1890000000" },
              { "itag": 249, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 52000, "url": "https://cdn.example/249?expire=1890000000" }
            ]
          }
        }
        """.trimIndent()

        val high = InnerTubeParsers.parsePlayerAudioCandidates(okPlayerJson, "ANDROID_VR", StreamingQuality.HIGH)
        assertTrue(high is InnerTubeParsers.PlayerParseResult.Success)
        val highSuccess = high as InnerTubeParsers.PlayerParseResult.Success
        assertEquals(251, highSuccess.selected.itag)
        assertEquals(-11.5f, highSuccess.selected.loudnessDb)

        val low = InnerTubeParsers.parsePlayerAudioCandidates(okPlayerJson, "ANDROID_VR", StreamingQuality.LOW)
        assertEquals(249, (low as InnerTubeParsers.PlayerParseResult.Success).selected.itag)

        val cipherOnlyJson = """
        {
          "playabilityStatus": { "status": "OK" },
          "streamingData": {
            "adaptiveFormats": [
              { "itag": 251, "mimeType": "audio/webm; codecs=\"opus\"", "bitrate": 160000, "signatureCipher": "s=abc&url=https://..." }
            ]
          }
        }
        """.trimIndent()
        val cipher = InnerTubeParsers.parsePlayerAudioCandidates(cipherOnlyJson, "WEB_REMIX", StreamingQuality.AUTO)
        assertTrue(cipher is InnerTubeParsers.PlayerParseResult.CipherRequired)

        val errorJson = """
        {
          "playabilityStatus": { "status": "LOGIN_REQUIRED", "reason": "Sign in to confirm you're not a bot" }
        }
        """.trimIndent()
        val err = InnerTubeParsers.parsePlayerAudioCandidates(errorJson, "ANDROID_VR", StreamingQuality.AUTO)
        assertTrue(err is InnerTubeParsers.PlayerParseResult.Error)
        assertEquals("LOGIN_REQUIRED", (err as InnerTubeParsers.PlayerParseResult.Error).status)
        assertNotNull((err).reason)
    }
}
