package cord.kasane.music.provider

import kotlinx.serialization.json.*

/** Reads only statuses scoped to the requested video, never an unrelated recommended row. */
object CloudLikeJsonParser {
    private fun status(value: String): CloudLikeState = when (value) {
        "LIKE" -> CloudLikeState.LIKED
        "DISLIKE" -> CloudLikeState.DISLIKED
        "INDIFFERENT" -> CloudLikeState.NEUTRAL
        else -> CloudLikeState.UNKNOWN
    }

    fun parse(root: JsonObject, videoId: String): CloudLikeState {
        for (renderer in CatalogJsonParser.objects(root, "likeButtonRenderer")) {
            val target = renderer.optJsonObject("target")?.optString("videoId")
                ?: renderer.optString("videoId")
            if (target == videoId) status(renderer.optString("likeStatus")).takeIf { it != CloudLikeState.UNKNOWN }?.let { return it }
        }
        // Player overlay is the current player, unlike the playlist/recommendation rows.
        root.optJsonObject("playerOverlays")?.let { overlays ->
            CatalogJsonParser.objects(overlays, "likeButtonRenderer").forEach { renderer ->
                val target = renderer.optJsonObject("target")?.optString("videoId").orEmpty()
                if (target.isEmpty() || target == videoId) {
                    val state = status(renderer.optString("likeStatus"))
                    if (state != CloudLikeState.UNKNOWN) return state
                }
            }
        }
        val toggles = mutableMapOf<String, Boolean>()
        for (renderer in CatalogJsonParser.objects(root, "toggleButtonRenderer")) {
            val endpoint = renderer.optJsonObject("defaultServiceEndpoint")?.optJsonObject("likeEndpoint") ?: continue
            if (endpoint.optJsonObject("target")?.optString("videoId") != videoId) continue
            val kind = endpoint.optString("status")
            if (kind in setOf("LIKE", "DISLIKE") && renderer.has("isToggled")) toggles[kind] = renderer.optBoolean("isToggled")
        }
        when {
            toggles["LIKE"] == true -> return CloudLikeState.LIKED
            toggles["DISLIKE"] == true -> return CloudLikeState.DISLIKED
            toggles["LIKE"] == false && toggles["DISLIKE"] == false -> return CloudLikeState.NEUTRAL
        }
        // Fallback for modern ViewModel responses: match likeButtonViewModel.likeStatusEntityKey to likeStatusEntity.
        val entities = CatalogJsonParser.objects(root, "likeStatusEntity")
            .mapNotNull { entity ->
                val key = entity.optString("key").takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val state = status(entity.optString("likeStatus")).takeIf { it != CloudLikeState.UNKNOWN } ?: return@mapNotNull null
                key to state
            }.toMap()
        if (entities.isNotEmpty()) {
            for (vm in CatalogJsonParser.objects(root, "likeButtonViewModel")) {
                val vmVideo = vm.optJsonObject("target")?.optString("videoId").orEmpty()
                if (vmVideo.isNotEmpty() && vmVideo != videoId) continue
                val key = vm.optString("likeStatusEntityKey")
                entities[key]?.let { return it }
            }
        }
        return CloudLikeState.UNKNOWN
    }

    /** Recognizes real YouTube Music write acknowledgements returned by rating endpoints. */
    fun hasRatingReceipt(root: JsonObject, expected: CloudLikeState): Boolean {
        val entityStates = CatalogJsonParser.objects(root, "likeStatusEntity")
            .map { status(it.optString("likeStatus")) }
            .filter { it != CloudLikeState.UNKNOWN }
        if (entityStates.isNotEmpty()) {
            return entityStates.any { it == expected } && entityStates.none { it != expected }
        }
        val actions = root.optJsonArray("actions") ?: return false
        for (element in actions) {
            val action = element as? JsonObject ?: continue
            val toast = action.optJsonObject("addToToastAction")
            if (toast != null) {
                val notification = CatalogJsonParser.objects(toast, "notificationTextRenderer").firstOrNull()
                    ?: CatalogJsonParser.objects(toast, "notificationActionRenderer").firstOrNull()
                if (notification != null) {
                    val hasSignIn = CatalogJsonParser.objects(notification, "modalEndpoint").isNotEmpty() ||
                        CatalogJsonParser.objects(notification, "signInEndpoint").isNotEmpty()
                    val text = CatalogJsonParser.text(notification.optJsonObject("successResponseText"))
                        .ifBlank { CatalogJsonParser.text(notification.optJsonObject("responseText")) }
                    if (!hasSignIn && text.isNotBlank()) return true
                }
            }
            if (action.has("updatePlaylistAction") || action.has("removeFromPlaylistAction") || action.has("addToPlaylistAction")) {
                return true
            }
            val actionEntity = action.optJsonObject("likeStatusEntity")
            if (actionEntity != null && status(actionEntity.optString("likeStatus")) == expected) {
                return true
            }
        }
        return false
    }
}
