package de.plauderki;
oneway interface IKiRueckruf {
  void geladen(long millis);
  void zusammengefasst(String text);
  void bereit();
  void stueck(int nr, String text);
  void fertig(int nr);
  void fehler(int nr, String text);
}
