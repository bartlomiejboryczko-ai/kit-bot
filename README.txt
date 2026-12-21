KitBot — Fabric 1.21.4

Wymagania:
- Minecraft 1.21.4
- Fabric Loader
- Fabric API dla 1.21.4
- Java 21
- Gradle (lub import projektu w IntelliJ IDEA)

Budowanie:
1. Otwórz folder projektu w IntelliJ IDEA jako projekt Gradle.
2. Poczekaj na pobranie zależności.
3. Uruchom zadanie Gradle: build
4. Gotowy JAR znajdziesz w: build/libs/KitBot-1.0.0.jar
5. Włóż JAR do folderu .minecraft/mods.

Użycie w grze:
- /start — uruchamia automatyzację
- /stop — zatrzymuje automatyzację

Ustawienia w KitBot.java:
- Komenda zestawu: KIT_COMMAND = "kit eda"
- Nazwy przedmiotów: CUBE_NAME i CHEQUE_NAME
- Przerwa między cyklami: COOLDOWN_TICKS

Ważne:
- To projekt źródłowy, nie skompilowany ani przetestowany na konkretnym serwerze.
- Serwer może używać innego GUI, nazw wyświetlanych lub ograniczeń kliknięć.
- Bot używa czeku przez standardową interakcję prawą ręką klienta.
- Używaj automatyzacji tylko tam, gdzie regulamin serwera na to pozwala.
