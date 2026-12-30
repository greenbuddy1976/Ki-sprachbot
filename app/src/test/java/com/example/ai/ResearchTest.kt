package com.example.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ResearchTest {
  @Test
  fun `the decision of the model is understood`() {
    assertNull(ResearchDecision.parse("NEIN"))
    assertNull(ResearchDecision.parse("Servus, mir geht es gut!"))
    assertEquals("Burg Trausnitz Bauzeit", ResearchDecision.parse("SUCHE: Burg Trausnitz Bauzeit"))
    assertEquals("Georg Elser", ResearchDecision.parse("SUCHE: Georg Elser - bei wenig bekannten Personen"))
    val year = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
    assertEquals("letzte Fußball-WM $year", ResearchDecision.parse("SUCHE: letzte Fußball-WM"))
    assertEquals("Wetter Landshut", ResearchDecision.parse("WETTER: Landshut"))
    assertEquals("Wetter Rosenheim", ResearchDecision.parse("**Suche:** \"Wetter Rosenheim\"".replace("**", "")))
  }

  @Test
  fun `an answer can ask for a search and is held back until that is clear`() {
    for (text in listOf("", "SU", "SUCHE: Burg", "**WETTER: Lands")) assertTrue(text, ResearchDecision.mayBecomeSearch(text))
    for (text in listOf("Servus", "Such dir was aus.", "Wetter ist schön")) assertFalse(text, ResearchDecision.mayBecomeSearch(text))
    assertEquals("Wetter Landshut", ResearchDecision.parseAnswer("WETTER: Landshut\nIch weiß es nicht.", "?"))
    assertEquals("Frage", ResearchDecision.parseAnswer("SUCHE: Stichworte", "Frage"))
    assertNull(ResearchDecision.parseAnswer("Servus! Ich suche: nichts.", "?"))
  }

  @Test
  fun `only questions about facts get the separate check`() {
    for (q in listOf("Wer war Georg Elser?", "wann wurde die burg trausnitz gebaut", "Wie viele Einwohner hat Bad Aibling?", "Was kostet das neue Samsung Fold?")) {
      assertTrue(q, ResearchDecision.isFactQuestion(q))
    }
    for (q in listOf("Servus, wie geht's dir?", "Wer bist du?", "Was machst du gerade?", "Erzähl mir einen Witz.", "Mir ist langweilig")) {
      assertFalse(q, ResearchDecision.isFactQuestion(q))
    }
  }

  @Test
  fun `spoken permission is understood`() {
    for (yes in listOf("Ja", "Ja bitte", "Na klar", "Okay, mach das", "Internet", "Live-Internetsuche", "Schau nach")) {
      assertEquals(yes, true, ResearchDecision.parseConsent(yes))
    }
    for (no in listOf("Nein", "Na, wir brauchen das nicht, passt schon", "Passt schon", "Lokal", "Lass mal", "Na", "Ja nicht suchen")) {
      assertEquals(no, false, ResearchDecision.parseConsent(no))
    }
    assertNull(ResearchDecision.parseConsent("Hm"))
  }

  @Test
  fun `weather and general news use their own service`() {
    assertEquals("Rosenheim", WebResearch.weatherPlace("Wetter Rosenheim morgen"))
    assertEquals("Bad Aibling", WebResearch.weatherPlace("Wie wird das Wetter in Bad Aibling?"))
    assertEquals("Rosenheim", WebResearch.weatherPlace("Wetter - Ort: Rosenheim"))
    assertNull(WebResearch.weatherPlace("Wetter heute"))
    assertNull(WebResearch.weatherPlace("Bundeskanzler"))
    assertTrue(WebResearch.isGeneralNews("Nachrichten heute"))
    assertFalse(WebResearch.isGeneralNews("Nachrichten Ukraine"))
  }

  @Test
  fun `only the passages about the question are taken from a page`() {
    val html = "<html><script>burg trausnitz var x = 1;</script><p>Die Burg Trausnitz in Landshut wurde ab " +
      "1204 von Herzog Ludwig dem Kelheimer erbaut &amp; sp&auml;ter erweitert.</p>" +
      "<p>Diese Seite verwendet Cookies, damit wir unser Angebot laufend verbessern können.</p></html>"
    assertEquals(
      "Die Burg Trausnitz in Landshut wurde ab 1204 von Herzog Ludwig dem Kelheimer erbaut & später erweitert.",
      WebResearch.relevantText("Burg Trausnitz Bauzeit", html)
    )
    assertFalse(WebResearch.isRelevant("Benzinpreis heute", ResearchSnippet("nocache", "npm package", "https://npmjs.com")))
  }

  @Test
  fun `the forecast is turned into sentences`() {
    val text = WebResearch.describeWeather(
      org.json.JSONObject(
        """{"current":{"temperature_2m":2.4,"weather_code":3},"daily":{"time":["2026-12-30","2026-12-31"],
          "weather_code":[3,73],"temperature_2m_max":[4.6,1.2],"temperature_2m_min":[-1.2,-4.0],
          "precipitation_probability_max":[10,80]}}"""
      )
    )
    assertEquals(
      "Jetzt 2 Grad, bedeckt. Heute: bedeckt, -1 bis 5 Grad, Regenwahrscheinlichkeit 10 Prozent. " +
        "Morgen: Schnee, -4 bis 1 Grad, Regenwahrscheinlichkeit 80 Prozent.",
      text
    )
  }

  @Test
  fun `adult websites are left out for teens`() {
    fun answer(vararg ips: String) =
      org.json.JSONObject("""{"Answer":[${ips.joinToString { """{"type":1,"data":"$it"}""" }}]}""")
    assertTrue(TeenFilter.isAllowedAnswer(answer("185.15.59.224")))
    assertFalse(TeenFilter.isAllowedAnswer(answer("0.0.0.0")))
    assertFalse(TeenFilter.isAllowedAnswer(org.json.JSONObject("{}")))
    assertTrue(TeenFilter.isOnBlockList("www.reddit.com"))
    assertFalse(TeenFilter.isOnBlockList("netflix.com"))
  }
}
