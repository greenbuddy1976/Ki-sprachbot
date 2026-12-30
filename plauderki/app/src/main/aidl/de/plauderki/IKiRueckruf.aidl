package de.plauderki;
oneway interface IKiRueckruf {
  /** "gemerkt" is the number of tokens restored from the last conversation. */
  void geladen(long millis, int gemerkt);
  void bereit();
  void stueck(int nr, String text);
  void fertig(int nr);
  void fehler(int nr, String text);
}
