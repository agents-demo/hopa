package com.hopa.feature.car

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class OverpassParserTest {
    private val json = """
        {
          "elements": [
            {
              "type": "node", "id": 1, "lat": 32.0735, "lon": 34.7925,
              "tags": {
                "amenity": "parking", "name": "Khan Parking", "fee": "yes",
                "capacity": "120", "parking": "multi-storey"
              }
            },
            {
              "type": "node", "id": 2, "lat": 32.0740, "lon": 34.7930,
              "tags": { "amenity": "parking", "name": "Free Lot", "fee": "no" }
            },
            {
              "type": "way", "id": 3, "center": { "lat": 32.0720, "lon": 34.7910 },
              "tags": {
                "amenity": "charging_station", "name": "EV Hub",
                "capacity": "4", "socket:type2": "6"
              }
            },
            {
              "type": "node", "id": 4, "lat": 32.0731, "lon": 34.7925,
              "tags": { "amenity": "parking", "name": "Private", "access": "private" }
            }
          ]
        }
    """.trimIndent()

    @Test
    fun `parses real parking and charging without inventing prices`() {
        val result = OverpassParser.parse(json, LatLng(32.0731, 34.7925), now = 1_000)

        assertEquals(2, result.parking.size)
        assertEquals(1, result.charging.size)
        assertFalse(result.parking.any { it.demo })
        assertEquals("Price at entrance", result.parking.first { it.title == "Khan Parking" }.price)
        assertEquals("Free", result.parking.first { it.title == "Free Lot" }.price)
        assertTrue(result.parking.all { it.availability == "Availability unknown" })
        assertTrue(result.parking.first { it.title == "Khan Parking" }.detail.contains("120 spaces"))
        assertTrue(result.charging.single().detail.contains("4 stalls"))
    }

    @Test
    fun `private parking is not offered`() {
        val result = OverpassParser.parse(json, LatLng(32.0731, 34.7925))

        assertFalse(result.parking.any { it.title == "Private" })
    }
}
