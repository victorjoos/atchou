package be.lasarriette.atchou.ui.admin

import be.lasarriette.atchou.data.AdminOverview
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminLogicTest {
  @Test fun toggledAddsAndRemoves() {
    assertEquals(listOf("a", "b"), toggled(listOf("a"), "b"))
    assertEquals(listOf("a"), toggled(listOf("a", "b"), "b"))
  }

  @Test fun addedTrimsAndIgnoresBlankOrDuplicate() {
    assertEquals(listOf("a", "b"), added(listOf("a"), " b "))
    assertEquals(listOf("a"), added(listOf("a"), "a"))
    assertEquals(listOf("a"), added(listOf("a"), "  "))
  }

  @Test fun validTimeAcceptsHhMm() {
    assertTrue(validTime("08:30"))
    assertTrue(validTime("8:30"))
    assertFalse(validTime("25:00"))
    assertFalse(validTime("soon"))
  }

  @Test fun overviewParsesServerPayload() {
    val json = """{"devices":[{"id":1,"name":"salon","created_at":"x","last_seen":null,"battery_pct":87.5,"battery_mv":3900,
      "expected_wake":null,"current_post_id":3,"users":["a@b.c"]}],
      "settings":{"children":["Léa"],"allowed_emails":["a@b.c"],"slots":["09:00"],"window_start":"07:00","window_end":"21:00","busy_interval_min":30,"decay_half_life_days":30.0},
      "admin_emails":["adm@b.c"],"push_enabled":true,"push_users":{"a@b.c":2},"log_available":true,"log_readable":false,
      "stats":{"posts":4,"shown":2,"pinned":1,"by_sender":[{"sender":"—","n":4}],"data_bytes":2500000,"started_at":"2026-01-01T00:00:00Z","now":"x"}}"""
    val o = Json { ignoreUnknownKeys = true }.decodeFromString<AdminOverview>(json)
    assertEquals(listOf("a@b.c"), o.devices.single().users)
    assertEquals(87.5, o.devices.single().batteryPct!!, 0.0)
    assertEquals("07:00", o.settings.windowStart)
    assertEquals(2, o.pushUsers["a@b.c"])
    assertEquals("2,5 Mo".replace(',', '.'), formatBytes(o.stats.dataBytes).replace(',', '.'))
  }
}
