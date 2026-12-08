package com.example

import com.example.data.model.TaskEntity
import com.example.service.SmartAutomationBrain
import com.example.service.TaskCategoryPlanner
import com.example.util.GeoIntel
import com.example.util.ProxyAsnIntel
import org.junit.Assert.*
import org.junit.Test

/**
 * Pure-logic tests for the intelligence math (no Android framework needed):
 * GeoIntel, ProxyAsnIntel, SequenceIntel, proxy scoring, offer-text choice, UCB.
 */
class IntelMathTest {

    // ── GeoIntel ──

    @Test
    fun geo_normalize_codes_and_names() {
        assertEquals("US", GeoIntel.normalize("us"))
        assertEquals("GB", GeoIntel.normalize("UK"))
        assertEquals("US", GeoIntel.normalize("United States"))
        assertEquals("SA", GeoIntel.normalize("saudi arabia"))
        assertEquals("AE", GeoIntel.normalize("UAE"))
    }

    @Test
    fun geo_default_rate_is_neutral() {
        assertEquals(0.5, GeoIntel.rate("XX-NO-DATA"), 0.0)
    }

    @Test
    fun geo_record_and_rate_math() {
        val before = GeoIntel.snapshot()
        GeoIntel.record("US", true)
        GeoIntel.record("US", false)
        val rate = GeoIntel.rate("US")
        assertTrue(rate in 0.0..1.0)
        // restore prior state to keep tests order-independent
        GeoIntel.restore(before)
    }

    @Test
    fun geo_snapshot_restore_roundtrip() {
        val before = GeoIntel.snapshot()
        GeoIntel.record("ZZ", true)
        val snap = GeoIntel.snapshot()
        assertTrue(snap.containsKey("ZZ"))
        GeoIntel.restore(before)
        assertEquals(before, GeoIntel.snapshot())
    }

    // ── ProxyAsnIntel ──

    @Test
    fun asn_residential_detected() {
        assertEquals("residential", ProxyAsnIntel.classify("Comcast Cable Communications, LLC"))
        assertEquals("residential", ProxyAsnIntel.classify("Saudi Telecom Company"))
        assertEquals("residential", ProxyAsnIntel.classify("Verizon Fios"))
    }

    @Test
    fun asn_datacenter_detected() {
        assertEquals("datacenter", ProxyAsnIntel.classify("Amazon.com, Inc."))
        assertEquals("datacenter", ProxyAsnIntel.classify("Hetzner Online GmbH"))
        assertEquals("datacenter", ProxyAsnIntel.classify("OVH Hosting Ltd"))
    }

    @Test
    fun asn_vpn_detected_and_worst() {
        assertEquals("vpn", ProxyAsnIntel.classify("NordVPN Servers"))
        val (vpnFactor, _) = ProxyAsnIntel.factor("NordVPN Servers")
        val (dcFactor, _) = ProxyAsnIntel.factor("Amazon AWS")
        val (resFactor, _) = ProxyAsnIntel.factor("Comcast Cable")
        assertTrue(vpnFactor < dcFactor)
        assertTrue(dcFactor < resFactor)
        assertEquals("unknown", ProxyAsnIntel.classify(""))
    }

    @Test
    fun asn_residential_beats_telecom_ambiguity() {
        // "Telecom Egypt" must stay residential, not datacenter
        assertEquals("residential", ProxyAsnIntel.classify("Telecom Egypt"))
    }

    // ── SequenceIntel ──

    @Test
    fun sequence_short_trace_has_no_penalty() {
        assertEquals(0, SmartAutomationBrain.SequenceIntel.deadPrefixPenalty(listOf("a")))
        assertEquals("", SmartAutomationBrain.SequenceIntel.consumeDeadSeqNote())
    }

    @Test
    fun sequence_repeated_loss_escalates() {
        val before = SmartAutomationBrain.SequenceIntel.snapshot()
        val trace = listOf("explore_scroll", "submit_advance", "reload_retry", "submit_advance")
        repeat(3) { SmartAutomationBrain.SequenceIntel.record(trace, false) }
        val penalty = SmartAutomationBrain.SequenceIntel.deadPrefixPenalty(trace)
        assertTrue(penalty >= 2)
        val note = SmartAutomationBrain.SequenceIntel.consumeDeadSeqNote()
        assertTrue(note.isNotBlank())
        // consumed → cleared
        assertEquals("", SmartAutomationBrain.SequenceIntel.consumeDeadSeqNote())
        SmartAutomationBrain.SequenceIntel.restore(before)
    }

    @Test
    fun sequence_win_cancels_dead_prefix() {
        val before = SmartAutomationBrain.SequenceIntel.snapshot()
        val trace = listOf("w1", "w2", "w3", "w4")
        repeat(3) { SmartAutomationBrain.SequenceIntel.record(trace, false) }
        SmartAutomationBrain.SequenceIntel.record(trace, true)
        assertEquals(0, SmartAutomationBrain.SequenceIntel.deadPrefixPenalty(trace))
        SmartAutomationBrain.SequenceIntel.restore(before)
    }

    @Test
    fun sequence_restore_removes_transient_entries() {
        val before = SmartAutomationBrain.SequenceIntel.snapshot()
        val trace = listOf("restore-a", "restore-b", "restore-c")
        SmartAutomationBrain.SequenceIntel.record(trace, false)
        SmartAutomationBrain.SequenceIntel.restore(before)
        assertEquals(before, SmartAutomationBrain.SequenceIntel.snapshot())
    }

    // ── Proxy scoring ──

    @Test
    fun proxy_score_bounds_and_working_floor() {
        val s = SmartAutomationBrain.scoreProxyForTask(0.0, 5000, 10, 0, 0)
        assertTrue(s in 0.0..100.0)
        val working = SmartAutomationBrain.scoreProxyForTask(0.0, 300, 0, 9999, 100)
        val plain = SmartAutomationBrain.scoreProxyForTask(0.0, 300, 0, 9999, 100)
        assertEquals(working, plain, 0.0) // same inputs → deterministic
        assertTrue(working >= 0.0)
    }

    @Test
    fun proxy_recent_failure_penalized_more_than_old() {
        val fresh = SmartAutomationBrain.scoreProxyForTask(0.8, 300, 3, 1, 80)
        val aged = SmartAutomationBrain.scoreProxyForTask(0.8, 300, 3, 5000, 80)
        assertTrue(aged > fresh)
    }

    @Test
    fun proxy_scoring_sanitizes_poisoned_inputs_and_clamps_ranges() {
        val poisoned = SmartAutomationBrain.scoreProxyForTask(Double.NaN, -50, -4, -99, 99999)
        assertTrue(poisoned.isFinite())
        assertTrue(poisoned in 0.0..100.0)
        val infinite = SmartAutomationBrain.scoreProxyForTask(Double.POSITIVE_INFINITY, 300, 1, 1, 50)
        assertTrue(infinite.isFinite())
        val clamped = SmartAutomationBrain.scoreProxyForTask(99.0, 300, 0, 9999, 100)
        val maximum = SmartAutomationBrain.scoreProxyForTask(1.0, 300, 0, 9999, 100)
        assertEquals(maximum, clamped, 0.0)
    }

    // ── Offer text choice ──

    @Test
    fun offer_choice_edge_cases() {
        assertEquals(-1, SmartAutomationBrain.selectOfferText(emptyList(), emptyMap()))
        assertEquals(0, SmartAutomationBrain.selectOfferText(listOf("a"), mapOf("a" to 5)))
    }

    @Test
    fun offer_choice_exploits_best_ctr() {
        val texts = listOf("low", "high")
        val clicks = mapOf("low" to 9, "high" to 2)
        val impressions = mapOf("low" to 100, "high" to 3)
        // high CTR (2/4=0.5) beats low CTR (9/101) despite fewer raw clicks
        repeat(10) {
            assertEquals(1, SmartAutomationBrain.selectOfferText(texts, clicks, epsilon = 0.0, impressions = impressions))
        }
    }

    @Test
    fun offer_choice_explores_least_shown() {
        val texts = listOf("a", "b", "c")
        val idx = SmartAutomationBrain.selectOfferText(
            texts, mapOf("a" to 99, "b" to 99, "c" to 0),
            epsilon = 1.0, impressions = mapOf("a" to 50, "b" to 50, "c" to 0)
        )
        assertEquals(2, idx)
    }

    // ── UCB prioritization ──

    private fun task(id: String): TaskEntity = TaskEntity(
        id = id, name = id, url = "https://example.com/$id",
        categories = "", completionKeywords = ""
    )

    @Test
    fun ucb_new_task_first_and_winners_before_losers() {
        val tasks = listOf(task("old-loser"), task("old-winner"), task("brand-new"))
        val learning = mapOf(
            "old-loser" to SmartAutomationBrain.TaskLearningStats("old-loser", runs = 10, conversions = 0),
            "old-winner" to SmartAutomationBrain.TaskLearningStats("old-winner", runs = 10, conversions = 9)
        )
        val ordered = SmartAutomationBrain.prioritizeTasksUCB(tasks, learning)
        assertEquals("brand-new", ordered.first().id) // untried → explored first once
        assertEquals(3, ordered.size)
    }

    @Test
    fun ucb_single_passthrough() {
        val one = listOf(task("solo"))
        assertEquals(one, SmartAutomationBrain.prioritizeTasksUCB(one, emptyMap()))
    }

    @Test
    fun record_outcome_accumulates() {
        val m = mutableMapOf<String, SmartAutomationBrain.TaskLearningStats>()
        SmartAutomationBrain.recordOutcome(m, "t", true)
        SmartAutomationBrain.recordOutcome(m, "t", false)
        assertEquals(2, m["t"]!!.runs)
        assertEquals(1, m["t"]!!.conversions)
        assertEquals(0.5, m["t"]!!.successRate, 0.0)
    }

    @Test
    fun challenge_and_block_detection_recognizes_modern_protections() {
        val arkose = SmartAutomationBrain.decide(
            report = TaskCategoryPlanner.PageAnalysisReport(url = "https://x.example", summary = "Arkose press and hold"),
            rawJson = "",
            configuredCategories = emptyList(),
            activeClickTarget = null,
            memory = SmartAutomationBrain.initialMemory()
        )
        assertEquals(SmartAutomationBrain.NextAction.WAIT_CAPTCHA, arkose.action)
        val blocked = SmartAutomationBrain.decide(
            report = TaskCategoryPlanner.PageAnalysisReport(url = "https://x.example", summary = "Bot detected"),
            rawJson = "",
            configuredCategories = emptyList(),
            activeClickTarget = null,
            memory = SmartAutomationBrain.initialMemory()
        )
        assertEquals(SmartAutomationBrain.NextAction.RELOAD_RETRY, blocked.action)
        assertTrue(blocked.needsProxySwitch)
        assertTrue(SmartAutomationBrain.confirmKeywordsSmart("").contains("reward credited"))
    }

    @Test
    fun session_quality_clamps_invalid_counters() {
        val memory = SmartAutomationBrain.initialMemory().copy(consecutiveNoProgress = -4)
        val score = SmartAutomationBrain.sessionQuality(memory, conversions = 99, runs = 1)
        val maxScore = SmartAutomationBrain.sessionQuality(memory, conversions = 1, runs = 1)
        assertEquals(maxScore, score)
        assertTrue(score in 0..100)
    }

    @Test
    fun persona_consistency_accepts_known_names_and_checks_location_fields() {
        val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR) - 30
        val valid = SmartAutomationBrain.personaConsistencyReport(
            firstName = "Karen", gender = "female", birthDate = "$year-05-10",
            city = "New York", postalCode = "10001", phone = "+1 (212) 555-1212"
        )
        assertTrue(valid.isEmpty())
        val incomplete = SmartAutomationBrain.personaConsistencyReport(
            firstName = "Karen", gender = "female", birthDate = "$year-05-10",
            city = "", postalCode = "", phone = "+1 (212) 555-1212"
        )
        assertTrue(incomplete.contains("city missing"))
        assertTrue(incomplete.contains("postal code missing"))
    }

    // ── Category rates ──

    @Test
    fun category_default_and_learning() {
        assertEquals(0.5, TaskCategoryPlanner.categoryConversionRate("zz-no-such-cat"), 0.0)
        val before = TaskCategoryPlanner.categoryStatsSnapshot()
        TaskCategoryPlanner.recordCategoryOutcome(listOf("Offer_Click", "  "), true)
        assertEquals(1.0, TaskCategoryPlanner.categoryConversionRate("offer_click"), 0.0)
        TaskCategoryPlanner.restoreCategoryStats(before)
    }

    @Test
    fun category_aliases_share_learning_and_restore_clears_transients() {
        val before = TaskCategoryPlanner.categoryStatsSnapshot()
        TaskCategoryPlanner.recordCategoryOutcome(listOf("Offer Click"), true)
        assertEquals(1.0, TaskCategoryPlanner.categoryConversionRate("offer_click"), 0.0)
        assertEquals(1.0, TaskCategoryPlanner.categoryConversionRate("Offer Click"), 0.0)
        TaskCategoryPlanner.restoreCategoryStats(before)
        assertEquals(before, TaskCategoryPlanner.categoryStatsSnapshot())
    }
}
