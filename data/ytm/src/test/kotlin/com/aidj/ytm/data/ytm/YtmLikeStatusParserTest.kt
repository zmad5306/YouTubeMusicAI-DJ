package com.aidj.ytm.data.ytm

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class YtmLikeStatusParserTest {

    private val json = Json { ignoreUnknownKeys = true }

    private fun parse(raw: String, videoId: String): Boolean? =
        YtmLikeStatusParser.parseIsLiked(json.parseToJsonElement(raw).jsonObject, videoId)

    @Test
    fun parsesLikeButtonRendererInPlaylistPanelTopLevelButtons() {
        val likedJson = """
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
                                    "contents": [
                                      {
                                        "playlistPanelVideoRenderer": {
                                          "videoId": "abc123",
                                          "selected": true,
                                          "menu": {
                                            "menuRenderer": {
                                              "topLevelButtons": [
                                                {
                                                  "likeButtonRenderer": {
                                                    "target": { "videoId": "abc123" },
                                                    "likeStatus": "LIKE"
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

        assertEquals(true, parse(likedJson, "abc123"))
        assertEquals(false, parse(likedJson.replace("\"LIKE\"", "\"INDIFFERENT\""), "abc123"))
        assertEquals(false, parse(likedJson.replace("\"LIKE\"", "\"DISLIKE\""), "abc123"))
    }

    @Test
    fun parsesInvertedToggleMenuServiceItemRendererForLikedAndUnlikedTracks() {
        val likedTrackJson = """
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
                                    "contents": [
                                      {
                                        "playlistPanelVideoRenderer": {
                                          "videoId": "vid1",
                                          "selected": true,
                                          "menu": {
                                            "menuRenderer": {
                                              "items": [
                                                {
                                                  "toggleMenuServiceItemRenderer": {
                                                    "defaultIcon": { "iconType": "DISLIKE" },
                                                    "defaultServiceEndpoint": {
                                                      "likeEndpoint": { "status": "DISLIKE" }
                                                    },
                                                    "toggledServiceEndpoint": {
                                                      "likeEndpoint": { "status": "INDIFFERENT" }
                                                    }
                                                  }
                                                },
                                                {
                                                  "toggleMenuServiceItemRenderer": {
                                                    "defaultIcon": { "iconType": "LIKE" },
                                                    "defaultServiceEndpoint": {
                                                      "likeEndpoint": { "status": "INDIFFERENT" }
                                                    },
                                                    "toggledServiceEndpoint": {
                                                      "likeEndpoint": { "status": "LIKE" }
                                                    }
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

        assertEquals(true, parse(likedTrackJson, "vid1"))

        val unlikedTrackJson = """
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
                                    "contents": [
                                      {
                                        "playlistPanelVideoRenderer": {
                                          "videoId": "vid1",
                                          "selected": true,
                                          "menu": {
                                            "menuRenderer": {
                                              "items": [
                                                {
                                                  "toggleMenuServiceItemRenderer": {
                                                    "defaultIcon": { "iconType": "LIKE" },
                                                    "defaultServiceEndpoint": {
                                                      "likeEndpoint": { "status": "LIKE" }
                                                    },
                                                    "toggledServiceEndpoint": {
                                                      "likeEndpoint": { "status": "INDIFFERENT" }
                                                    }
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

        assertEquals(false, parse(unlikedTrackJson, "vid1"))
    }

    @Test
    fun parsesIsToggledTrueOnLikeToggleMenuItem() {
        val toggledLikedJson = """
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
                                    "contents": [
                                      {
                                        "playlistPanelVideoRenderer": {
                                          "videoId": "vid2",
                                          "menu": {
                                            "menuRenderer": {
                                              "items": [
                                                {
                                                  "toggleMenuServiceItemRenderer": {
                                                    "isToggled": true,
                                                    "defaultIcon": { "iconType": "LIKE" },
                                                    "defaultServiceEndpoint": {
                                                      "likeEndpoint": { "status": "LIKE" }
                                                    },
                                                    "toggledServiceEndpoint": {
                                                      "likeEndpoint": { "status": "INDIFFERENT" }
                                                    }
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

        assertEquals(true, parse(toggledLikedJson, "vid2"))
    }

    @Test
    fun parsesWrapperRendererAndCounterpart() {
        val wrapperJson = """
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
                                    "contents": [
                                      {
                                        "playlistPanelVideoWrapperRenderer": {
                                          "primaryRenderer": {
                                            "playlistPanelVideoRenderer": {
                                              "videoId": "audioId",
                                              "selected": true,
                                              "menu": {
                                                "menuRenderer": {
                                                  "topLevelButtons": [
                                                    {
                                                      "likeButtonRenderer": {
                                                        "likeStatus": "LIKE"
                                                      }
                                                    }
                                                  ]
                                                }
                                              }
                                            }
                                          },
                                          "counterpart": [
                                            {
                                              "counterpartRenderer": {
                                                "playlistPanelVideoRenderer": {
                                                  "videoId": "videoCounterpartId"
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
                          }
                        }
                      ]
                    }
                  }
                }
              }
            }
        """.trimIndent()

        assertEquals(true, parse(wrapperJson, "audioId"))
        // Falls back to selected primaryRenderer when counterpart lacks menu
        assertEquals(true, parse(wrapperJson, "videoCounterpartId"))
    }

    @Test
    fun parsesPlayerOverlaysAndFrameworkUpdatesFallback() {
        val overlayJson = """
            {
              "playerOverlays": {
                "playerOverlayRenderer": {
                  "actions": [
                    {
                      "likeButtonRenderer": {
                        "target": { "videoId": "ov1" },
                        "likeStatus": "LIKE"
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        assertEquals(true, parse(overlayJson, "ov1"))

        val entityJson = """
            {
              "frameworkUpdates": {
                "entityBatchUpdate": {
                  "mutations": [
                    {
                      "entityKey": "like_status_ent1",
                      "payload": {
                        "likeStatusEntity": {
                          "key": "like_status_ent1",
                          "likeStatus": "LIKE"
                        }
                      }
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        assertEquals(true, parse(entityJson, "ent1"))
    }

    @Test
    fun returnsNullWhenNoRatingDataPresent() {
        assertNull(parse("""{"contents":{}}""", "missing"))
    }
}
