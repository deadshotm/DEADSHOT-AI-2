package com.deadshot.ai.core.media

/**
 * Strict parser for owner-entered data visuals.
 *
 * It deliberately accepts a tiny comma-separated row grammar rather than trying to repair
 * ambiguous scientific values. Source authenticity is checked separately by the research ledger
 * and CreatorTimelineValidator.
 */
object CreatorTimelineDataVisualDraftParser {
    fun parseChartRows(raw: String): List<CreatorChartPoint> {
        val rows = raw.lineSequence().map(String::trim).filter(String::isNotBlank).toList()
        require(rows.size in 2..24) { "Chart data must contain 2–24 non-empty rows." }
        val points = rows.mapIndexed { index, row ->
            val cells = row.split(',', limit = 2)
            require(cells.size == 2) { "Chart row ${index + 1} must be Label,Value." }
            val label = cells[0].trim()
            require(label.length in 1..32) { "Chart row ${index + 1} needs a label of 1–32 characters." }
            val value = cells[1].trim().toDoubleOrNull()
                ?: throw IllegalArgumentException("Chart row ${index + 1} has an invalid decimal value.")
            require(value.isFinite() && value in -1.0e12..1.0e12) {
                "Chart row ${index + 1} must contain a finite value between -1e12 and 1e12."
            }
            CreatorChartPoint(label, value)
        }
        require(points.map { it.label }.distinct().size == points.size) {
            "Chart labels must be unique."
        }
        return points
    }

    fun parseMapRows(raw: String): List<CreatorMapPoint> {
        val rows = raw.lineSequence().map(String::trim).filter(String::isNotBlank).toList()
        require(rows.size in 2..50) { "Map data must contain 2–50 non-empty coordinate rows." }
        val points = rows.mapIndexed { index, row ->
            val cells = row.split(',', limit = 3)
            require(cells.size == 3) { "Map row ${index + 1} must be Label,Latitude,Longitude." }
            val label = cells[0].trim()
            require(label.length in 1..40) { "Map row ${index + 1} needs a label of 1–40 characters." }
            val latitude = cells[1].trim().toDoubleOrNull()
                ?: throw IllegalArgumentException("Map row ${index + 1} has an invalid latitude.")
            val longitude = cells[2].trim().toDoubleOrNull()
                ?: throw IllegalArgumentException("Map row ${index + 1} has an invalid longitude.")
            require(latitude.isFinite() && latitude in -90.0..90.0) {
                "Map row ${index + 1} latitude must be between -90 and 90."
            }
            require(longitude.isFinite() && longitude in -180.0..180.0) {
                "Map row ${index + 1} longitude must be between -180 and 180."
            }
            CreatorMapPoint(label, latitude, longitude)
        }
        require(points.map { it.label }.distinct().size == points.size) {
            "Map labels must be unique."
        }
        return points
    }
}
