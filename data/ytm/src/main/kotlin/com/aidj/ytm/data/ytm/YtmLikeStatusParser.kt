package com.aidj.ytm.data.ytm

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Extracts whether a track is currently liked ("LIKE") from a YouTube Music
 * `/youtubei/v1/next` (`WEB_REMIX`) JSON response.
 *
 * Returns `true` if liked, `false` if definitively not liked (`INDIFFERENT` or `DISLIKE`),
 * or `null` if no authenticated rating metadata was present.
 */
internal object YtmLikeStatusParser {

    fun parseIsLiked(root: JsonObject, videoId: String): Boolean? {
        // 1. Player overlay actions (when present on WEB_REMIX / watch responses)
        parseFromPlayerOverlays(root, videoId)?.let { return it }

        // 2. Watch queue playlistPanelVideoRenderer (direct or wrapper/counterpart)
        parseFromPlaylistPanel(root, videoId)?.let { return it }

        // 3. Any likeButtonRenderer in the tree explicitly targeting this videoId
        findLikeButtonRenderer(root, videoId)?.let { return it }

        // 4. Entity batch update mutations (likeStatusEntity)
        parseFromFrameworkUpdates(root, videoId)?.let { return it }

        return null
    }

    private fun parseFromPlayerOverlays(root: JsonObject, videoId: String): Boolean? {
        val overlayRenderer = root["playerOverlays"]
            ?.asObjectOrNull()
            ?.get("playerOverlayRenderer")
            ?.asObjectOrNull()
            ?: return null

        val actions = overlayRenderer["actions"]?.asArrayOrNull()
        if (actions != null) {
            val matching = actions.firstNotNullOfOrNull { element ->
                val likeButton = element.asObjectOrNull()?.get("likeButtonRenderer")?.asObjectOrNull()
                if (likeButton != null && matchesVideoIdOrUnspecified(likeButton, videoId)) {
                    parseLikeButtonRenderer(likeButton)
                } else {
                    null
                }
            }
            if (matching != null) return matching
        }

        return findLikeButtonRenderer(overlayRenderer, videoId, allowUnspecifiedTarget = true)
    }

    private fun parseFromPlaylistPanel(root: JsonObject, videoId: String): Boolean? {
        val tabs = root["contents"]
            ?.asObjectOrNull()
            ?.get("singleColumnMusicWatchNextResultsRenderer")
            ?.asObjectOrNull()
            ?.get("tabbedRenderer")
            ?.asObjectOrNull()
            ?.get("watchNextTabbedResultsRenderer")
            ?.asObjectOrNull()
            ?.get("tabs")
            ?.asArrayOrNull()
            ?: return null

        val renderers = mutableListOf<JsonObject>()
        for (tab in tabs) {
            val contents = tab.asObjectOrNull()
                ?.get("tabRenderer")
                ?.asObjectOrNull()
                ?.get("content")
                ?.asObjectOrNull()
                ?.get("musicQueueRenderer")
                ?.asObjectOrNull()
                ?.get("content")
                ?.asObjectOrNull()
                ?.get("playlistPanelRenderer")
                ?.asObjectOrNull()
                ?.get("contents")
                ?.asArrayOrNull()
                ?: continue

            for (entry in contents) {
                val obj = entry.asObjectOrNull() ?: continue
                obj["playlistPanelVideoRenderer"]?.asObjectOrNull()?.let { renderers.add(it) }
                obj["playlistPanelVideoWrapperRenderer"]?.asObjectOrNull()?.let { wrapper ->
                    wrapper["primaryRenderer"]
                        ?.asObjectOrNull()
                        ?.get("playlistPanelVideoRenderer")
                        ?.asObjectOrNull()
                        ?.let { renderers.add(it) }

                    wrapper["counterpart"]?.asArrayOrNull()?.forEach { counterpart ->
                        counterpart.asObjectOrNull()
                            ?.get("counterpartRenderer")
                            ?.asObjectOrNull()
                            ?.get("playlistPanelVideoRenderer")
                            ?.asObjectOrNull()
                            ?.let { renderers.add(it) }
                    }
                }
            }
        }

        if (renderers.isEmpty()) return null

        // Prefer exact videoId match, then selected item (handles ATV/OMV remapping), then first item
        val candidates = buildList {
            renderers.filter { it["videoId"]?.asStringOrNull() == videoId }.forEach { add(it) }
            renderers.filter { it["selected"]?.asBooleanOrNull() == true && it !in this }.forEach { add(it) }
            if (isEmpty()) add(renderers.first())
        }

        for (renderer in candidates) {
            parseFromVideoRenderer(renderer)?.let { return it }
        }
        return null
    }

    private fun parseFromVideoRenderer(renderer: JsonObject): Boolean? {
        val menuRenderer = renderer["menu"]
            ?.asObjectOrNull()
            ?.get("menuRenderer")
            ?.asObjectOrNull()
            ?: return null

        // 2a. Explicit topLevelButtons[].likeButtonRenderer
        menuRenderer["topLevelButtons"]?.asArrayOrNull()?.forEach { button ->
            val obj = button.asObjectOrNull() ?: return@forEach
            obj["likeButtonRenderer"]?.asObjectOrNull()?.let { likeButton ->
                parseLikeButtonRenderer(likeButton)?.let { return it }
            }
        }

        // 2b. Menu items (toggleMenuServiceItemRenderer / menuServiceItemRenderer)
        menuRenderer["items"]?.asArrayOrNull()?.forEach { item ->
            val obj = item.asObjectOrNull() ?: return@forEach
            obj["toggleMenuServiceItemRenderer"]?.asObjectOrNull()?.let { toggle ->
                parseToggleMenuItem(toggle)?.let { return it }
            }
            obj["menuServiceItemRenderer"]?.asObjectOrNull()?.let { menuItem ->
                parseSimpleMenuItem(menuItem)?.let { return it }
            }
        }

        return null
    }

    private fun parseLikeButtonRenderer(likeButton: JsonObject): Boolean? {
        likeButton["likeStatus"]?.asStringOrNull()?.let { status ->
            return statusToIsLiked(status)
        }
        likeButton["isLiked"]?.asBooleanOrNull()?.let { return it }
        return null
    }

    private fun parseToggleMenuItem(toggle: JsonObject): Boolean? {
        val defaultStatus = toggle["defaultServiceEndpoint"]
            ?.asObjectOrNull()
            ?.get("likeEndpoint")
            ?.asObjectOrNull()
            ?.get("status")
            ?.asStringOrNull()
        val toggledStatus = toggle["toggledServiceEndpoint"]
            ?.asObjectOrNull()
            ?.get("likeEndpoint")
            ?.asObjectOrNull()
            ?.get("status")
            ?.asStringOrNull()

        if (defaultStatus == null && toggledStatus == null) return null

        val defaultIcon = toggle["defaultIcon"]
            ?.asObjectOrNull()
            ?.get("iconType")
            ?.asStringOrNull()
        val toggledIcon = toggle["toggledIcon"]
            ?.asObjectOrNull()
            ?.get("iconType")
            ?.asStringOrNull()

        val isLikeToggle = defaultStatus.equals("LIKE", ignoreCase = true) ||
            toggledStatus.equals("LIKE", ignoreCase = true) ||
            isLikeIcon(defaultIcon) ||
            isLikeIcon(toggledIcon)

        if (!isLikeToggle) return null

        val isToggled = toggle["isToggled"]?.asBooleanOrNull() == true
        // The active endpoint describes what clicking the menu item WILL request.
        val activeStatus = if (isToggled) toggledStatus else defaultStatus
        val inactiveStatus = if (isToggled) defaultStatus else toggledStatus

        return when {
            activeStatus.equals("INDIFFERENT", ignoreCase = true) &&
                (inactiveStatus.equals("LIKE", ignoreCase = true) || isLikeIcon(defaultIcon) || isLikeIcon(toggledIcon)) -> true
            activeStatus.equals("LIKE", ignoreCase = true) -> false
            else -> null
        }
    }

    private fun parseSimpleMenuItem(menuItem: JsonObject): Boolean? {
        val status = menuItem["serviceEndpoint"]
            ?.asObjectOrNull()
            ?.get("likeEndpoint")
            ?.asObjectOrNull()
            ?.get("status")
            ?.asStringOrNull()
            ?: return null

        val icon = menuItem["icon"]
            ?.asObjectOrNull()
            ?.get("iconType")
            ?.asStringOrNull()

        return when {
            status.equals("INDIFFERENT", ignoreCase = true) && isLikeIcon(icon) -> true
            status.equals("LIKE", ignoreCase = true) -> false
            else -> null
        }
    }

    private fun findLikeButtonRenderer(
        element: JsonElement,
        videoId: String,
        allowUnspecifiedTarget: Boolean = false,
        depth: Int = 0,
    ): Boolean? {
        if (depth > 20) return null
        return when (element) {
            is JsonObject -> {
                element["likeButtonRenderer"]?.asObjectOrNull()?.let { likeButton ->
                    val targetVideoId = likeButton["target"]
                        ?.asObjectOrNull()
                        ?.get("videoId")
                        ?.asStringOrNull()
                    if (targetVideoId == videoId || (allowUnspecifiedTarget && targetVideoId == null)) {
                        parseLikeButtonRenderer(likeButton)?.let { return it }
                    }
                }
                for (value in element.values) {
                    findLikeButtonRenderer(value, videoId, allowUnspecifiedTarget, depth + 1)
                        ?.let { return it }
                }
                null
            }
            is JsonArray -> {
                for (item in element) {
                    findLikeButtonRenderer(item, videoId, allowUnspecifiedTarget, depth + 1)
                        ?.let { return it }
                }
                null
            }
            else -> null
        }
    }

    private fun parseFromFrameworkUpdates(root: JsonObject, videoId: String): Boolean? {
        val mutations = root["frameworkUpdates"]
            ?.asObjectOrNull()
            ?.get("entityBatchUpdate")
            ?.asObjectOrNull()
            ?.get("mutations")
            ?.asArrayOrNull()
            ?: return null

        val entities = mutations.mapNotNull { mutation ->
            val obj = mutation.asObjectOrNull() ?: return@mapNotNull null
            val entity = obj["payload"]
                ?.asObjectOrNull()
                ?.get("likeStatusEntity")
                ?.asObjectOrNull()
                ?: return@mapNotNull null
            val key = obj["entityKey"]?.asStringOrNull() ?: entity["key"]?.asStringOrNull()
            val status = entity["likeStatus"]?.asStringOrNull() ?: return@mapNotNull null
            key to status
        }

        if (entities.isEmpty()) return null

        val matched = entities.firstOrNull { it.first?.contains(videoId) == true }
            ?: entities.singleOrNull()
            ?: return null

        return statusToIsLiked(matched.second)
    }

    private fun matchesVideoIdOrUnspecified(likeButton: JsonObject, videoId: String): Boolean {
        val targetVideoId = likeButton["target"]
            ?.asObjectOrNull()
            ?.get("videoId")
            ?.asStringOrNull()
        return targetVideoId == null || targetVideoId == videoId
    }

    private fun isLikeIcon(iconType: String?): Boolean =
        iconType.equals("LIKE", ignoreCase = true) ||
            iconType.equals("FAVORITE", ignoreCase = true)

    private fun statusToIsLiked(status: String): Boolean? = when (status.uppercase()) {
        "LIKE" -> true
        "INDIFFERENT", "DISLIKE" -> false
        else -> null
    }

    private fun JsonElement.asObjectOrNull(): JsonObject? =
        runCatching { jsonObject }.getOrNull()

    private fun JsonElement.asArrayOrNull(): JsonArray? =
        runCatching { jsonArray }.getOrNull()

    private fun JsonElement.asStringOrNull(): String? =
        runCatching { jsonPrimitive.contentOrNull }.getOrNull()

    private fun JsonElement.asBooleanOrNull(): Boolean? =
        runCatching { jsonPrimitive.booleanOrNull }.getOrNull()
}
