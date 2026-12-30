package de.plauderki;
import de.plauderki.IKiRueckruf;
// Everything is oneway, so a hanging model can never block the screen.
oneway interface IKi {
  /** Loads the model unless it is loaded already. */
  void laden(String modell, boolean grafikchip, IKiRueckruf ruf);
  /** Starts a conversation with the instruction and the messages so far; shortens "alt" first. */
  void gespraech(String anweisung, String verlaufJson, String alt, IKiRueckruf ruf);
  void fragen(int nr, String text, IKiRueckruf ruf);
  void abbrechen();
}
