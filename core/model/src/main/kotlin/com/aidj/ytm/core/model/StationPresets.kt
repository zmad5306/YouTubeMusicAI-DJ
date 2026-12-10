package com.aidj.ytm.core.model

object BuiltInCatalog {
    val defaultStations: List<StationPreset> = listOf(
        StationPreset(
            id = "station_personal_ai",
            title = "My Personal AI DJ",
            subtitle = "Curated from your YouTube Music taste & live reactions",
            seedPrompt = "Start a personalized radio station blending the listener's favorite artists, liked tracks, and adjacent discoveries with great flow.",
            isPersonalSeed = true,
        ),
        StationPreset(
            id = "station_drive_energy",
            title = "Drive Time Energy",
            subtitle = "Upbeat momentum for highway & morning commutes",
            seedPrompt = "Upbeat, driving, high-momentum tracks great for cruising on the highway — crisp rhythm and zero sleepy fillers.",
            isPersonalSeed = true,
        ),
        StationPreset(
            id = "station_late_night",
            title = "Late Night Chill",
            subtitle = "Atmospheric, smooth grooves for night driving",
            seedPrompt = "Smooth, atmospheric, late-night driving music — warm grooves, mellow energy, nocturnal mood.",
            isPersonalSeed = true,
        ),
        StationPreset(
            id = "station_deep_cuts",
            title = "Discovery Deep Cuts",
            subtitle = "Fresh artists and lesser-known gems adjacent to your taste",
            seedPrompt = "High-discovery radio focusing on fresh artists, album deep cuts, and unexpected gems adjacent to the listener's taste.",
            isPersonalSeed = true,
        ),
    )

    val quickVibePivots: List<QuickVibePivot> = listOf(
        QuickVibePivot(
            id = "pivot_more_energy",
            title = "More Energy",
            subtitle = "Pick up the tempo and punch",
            steeringPrompt = "Pick up the energy and tempo noticeably — give me punchier, more driving tracks right away.",
        ),
        QuickVibePivot(
            id = "pivot_chill_out",
            title = "Chill It Out",
            subtitle = "Dial it back to something smoother",
            steeringPrompt = "Bring the energy down to a relaxed, smooth, laid-back groove.",
        ),
        QuickVibePivot(
            id = "pivot_curveball",
            title = "Total Curveball",
            subtitle = "Head in a completely different direction",
            steeringPrompt = "Completely switch musical direction — jump to a totally different genre, era, and feel from what was just playing.",
        ),
        QuickVibePivot(
            id = "pivot_familiar",
            title = "Familiar Favorites",
            subtitle = "Lean into songs and artists I know",
            steeringPrompt = "Play well-known favorites and artists closely anchored to my YouTube Music liked songs and history.",
        ),
        QuickVibePivot(
            id = "pivot_instrumental",
            title = "More Instrumental",
            subtitle = "Less vocals, more grooves & beats",
            steeringPrompt = "Shift toward instrumental or minimal-vocal tracks — groovy beats, atmospheric instrumentals, or focus-friendly jams.",
        ),
    )
}
