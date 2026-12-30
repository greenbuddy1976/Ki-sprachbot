package de.plauderki;
import de.plauderki.IKiRueckruf;
// Everything is oneway, so a hanging model can never block the screen.
oneway interface IKi {
  void laden(String modell, IKiRueckruf ruf);
  /** Reads the conversation so far in advance. "nachrichten" is a JSON list of {rolle, text}. */
  void vorlesen(String nachrichten, IKiRueckruf ruf);
  void fragen(int nr, String nachrichten, int hoechstens, float hitze, IKiRueckruf ruf);
  void abbrechen();
  void sichern();
}
