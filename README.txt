ROUTE RECORDER (Fabric, Minecraft 1.21.4, Java 21) - bez cheatów, bez /tp

F8 - mod sam idzie na X4.303 Z-7.434, po dojściu zaczyna nagrywać (ruch, bieg, skoki, PPM, kamera)
F9 - koniec nagrywania (zapis w config/routerec_route.txt)
F6 - mod sam idzie na X11.700 Z-11.300, po dojściu odtwarza nagraną trasę
F7 - stop; żeby ruszyć znowu naciśnij F6

Punkty startowe można zmienić w config/routerec.properties (tworzy się po 1. uruchomieniu).

BUDOWANIE .jar:
 A) GitHub (najprościej): wrzuć cały ten folder jako nowe repozytorium na GitHub ->
    zakładka Actions -> "Build mod" -> po zakończeniu pobierz artefakt "routerec-jar".
 B) Lokalnie: zainstaluj JDK 21 + Gradle 8.12 i w tym folderze uruchom: gradle build
    -> build/libs/routerec-1.0.0.jar do folderu mods (Fabric Loader + Fabric API 1.21.4).
