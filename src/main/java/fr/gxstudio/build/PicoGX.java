package fr.gxstudio.build;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Envoi d'une cartouche vers la PicoGX de Rodrik (0.9.0).
 *
 * La PicoGX branchee en USB-C a un PC se presente comme un lecteur de sa carte microSD. Son mode
 * developpeur (firmware 1.0.4 et suivants) lit dans PicoGX.cfg, a la racine de la carte :
 * <pre>
 * [Special]
 * AutoFlash=Dev/MonJeu.cpr
 * </pre>
 * et, a chaque mise sous tension de la console, flashe ce fichier et le lance sans menu.
 * Ici : trouver la carte, y copier le .cpr dans Dev/, regler AutoFlash sans toucher au reste du
 * fichier, puis ejecter la carte. Il reste a debrancher le cable USB et a rallumer la console
 * (procedure de Rodrik : https://github.com/Neo2003/PicoGX/blob/main/Programming.md).
 */
public final class PicoGX {
    private PicoGX() { }

    public static final String CFG = "PicoGX.cfg";
    public static final String DEV_DIR = "Dev";

    /** Cartes SD de PicoGX montees : volumes dont la racine contient PicoGX.cfg ou le dossier saves/. */
    public static List<Path> findCards() {
        List<Path> roots = new ArrayList<>();
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        String user = System.getProperty("user.name", "");
        if (os.contains("win")) {
            for (java.io.File r : java.io.File.listRoots()) roots.add(r.toPath());
        } else if (os.contains("mac")) {
            addChildren(roots, Paths.get("/Volumes"));
        } else {
            addChildren(roots, Paths.get("/media", user));
            addChildren(roots, Paths.get("/run/media", user));
            addChildren(roots, Paths.get("/media"));
            addChildren(roots, Paths.get("/mnt"));
        }
        List<Path> cards = new ArrayList<>();
        for (Path r : roots) if (looksLikeCard(r) && !cards.contains(r)) cards.add(r);
        return cards;
    }

    private static void addChildren(List<Path> out, Path dir) {
        if (!Files.isDirectory(dir)) return;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) if (Files.isDirectory(p)) out.add(p);
        } catch (IOException | SecurityException ignored) { }
    }

    /** racine de carte PicoGX : PicoGX.cfg (quelle que soit la casse) ou le dossier saves/ */
    public static boolean looksLikeCard(Path root) {
        try {
            if (!Files.isDirectory(root)) return false;
            if (findCfg(root) != null) return true;
            return Files.isDirectory(root.resolve("saves"));
        } catch (Exception e) { return false; }
    }

    static Path findCfg(Path root) {
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(root)) {
            for (Path p : ds) if (p.getFileName().toString().equalsIgnoreCase(CFG) && Files.isRegularFile(p)) return p;
        } catch (IOException | SecurityException ignored) { }
        return null;
    }

    /** nom de fichier sur une carte FAT/exFAT : lettres, chiffres, - et _ (le menu de la PicoGX l'affiche tel quel) */
    public static String cardName(Path cpr) {
        String n = cpr.getFileName().toString();
        String base = n.replaceFirst("(?i)\\.(cpr|bin)$", "");
        String ext = n.length() > base.length() ? n.substring(base.length()).toLowerCase(Locale.ROOT) : ".cpr";
        base = java.text.Normalizer.normalize(base, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replaceAll("[^A-Za-z0-9_-]", "_");
        if (base.isEmpty()) base = "jeu";
        return base + ext;
    }

    /**
     * Copie la cartouche dans Dev/ et regle AutoFlash. Rend le chemin AutoFlash ecrit (Dev/xxx.cpr).
     * Chaque fichier est force sur la carte (fsync) avant de rendre la main.
     */
    public static String send(Path card, Path cpr, Consumer<String> log) throws IOException {
        if (!Files.isRegularFile(cpr)) throw new IOException("cartouche introuvable : " + cpr);
        Path dev = card.resolve(DEV_DIR);
        Files.createDirectories(dev);
        String name = cardName(cpr);
        Path dst = dev.resolve(name);
        Path tmp = dev.resolve(name + ".tmp");
        Files.copy(cpr, tmp, StandardCopyOption.REPLACE_EXISTING);
        force(tmp);
        Files.move(tmp, dst, StandardCopyOption.REPLACE_EXISTING);
        log.accept("PicoGX : " + Files.size(dst) + " octets copiés dans " + dst);
        String entry = DEV_DIR + "/" + name;
        setAutoFlash(card, entry, log);
        return entry;
    }

    /** ecrit (entry != null) ou commente (entry == null) la ligne AutoFlash de [Special], le reste du fichier intact */
    public static void setAutoFlash(Path card, String entry, Consumer<String> log) throws IOException {
        Path cfg = findCfg(card);
        String text = cfg != null ? Files.readString(cfg, StandardCharsets.ISO_8859_1) : "";
        String nl = text.contains("\r\n") ? "\r\n" : "\n";
        List<String> lines = new ArrayList<>(Arrays.asList(text.split("\\r?\\n", -1)));
        if (!lines.isEmpty() && lines.get(lines.size() - 1).isEmpty()) lines.remove(lines.size() - 1);
        int special = -1, end = lines.size();
        for (int i = 0; i < lines.size(); i++) {
            String t = lines.get(i).trim();
            if (t.startsWith("[")) {
                if (special >= 0) { end = i; break; }
                if (t.equalsIgnoreCase("[Special]")) special = i;
            }
        }
        boolean done = false;
        if (special >= 0) {
            for (int i = special + 1; i < end; i++) {
                String t = lines.get(i).trim();
                if (entry != null && t.startsWith("# AutoFlash") && t.contains("retire par GX Studio")) {
                    lines.set(i, "AutoFlash=" + entry);          // ligne que GX Studio avait mise en commentaire
                    done = true;
                    break;
                }
                if (t.regionMatches(true, 0, "AutoFlash", 0, 9) && t.substring(9).trim().startsWith("=")) {
                    if (entry != null) lines.set(i, "AutoFlash=" + entry);
                    else lines.set(i, "# AutoFlash" + t.substring(9).trim() + "   (retire par GX Studio : retour au menu)");
                    done = true;
                    break;
                }
            }
            if (!done && entry != null) {
                int at = end;
                while (at > special + 1 && lines.get(at - 1).trim().isEmpty()) at--;
                lines.add(at, "AutoFlash=" + entry);
                done = true;
            }
        } else if (entry != null) {
            if (!lines.isEmpty() && !lines.get(lines.size() - 1).trim().isEmpty()) lines.add("");
            lines.add("# Mode developpeur (GX Studio) : la PicoGX flashe et lance ce jeu a chaque mise sous tension");
            lines.add("[Special]");
            lines.add("AutoFlash=" + entry);
            done = true;
        }
        if (!done) { log.accept("PicoGX : pas de ligne AutoFlash, rien à retirer"); return; }
        Path out = cfg != null ? cfg : card.resolve(CFG);
        Files.writeString(out, String.join(nl, lines) + nl, StandardCharsets.ISO_8859_1);
        force(out);
        log.accept(entry != null ? "PicoGX : " + out.getFileName() + " → AutoFlash=" + entry
                : "PicoGX : AutoFlash retiré de " + out.getFileName() + " (la console rouvrira le menu)");
    }

    private static void force(Path f) {
        try (FileChannel ch = FileChannel.open(f, StandardOpenOption.WRITE)) { ch.force(true); } catch (IOException ignored) { }
    }

    /**
     * Ejecte la carte (demontage propre, cache vide). Rend true si le systeme l'a confirme ;
     * sinon il faut l'ejecter a la main avant de debrancher.
     */
    public static boolean eject(Path card, Consumer<String> log) {
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        try {
            if (os.contains("win")) {
                String drive = card.getRoot().toString().replace("\\", "");
                return exec(log, "powershell", "-NoProfile", "-Command",
                        "(New-Object -ComObject Shell.Application).Namespace(17).ParseName('" + drive + "').InvokeVerb('Eject'); Start-Sleep -Seconds 2");
            }
            if (os.contains("mac")) return exec(log, "diskutil", "eject", card.toString());
            exec(log, "sync");
            String dev = output("findmnt", "-n", "-o", "SOURCE", "--target", card.toString());
            if (dev == null || dev.isBlank()) { log.accept("PicoGX : périphérique de " + card + " introuvable (findmnt)"); return false; }
            dev = dev.trim();
            if (!exec(log, "udisksctl", "unmount", "-b", dev)) return exec(log, "umount", card.toString());
            String disk = output("lsblk", "-no", "PKNAME", dev);
            exec(log, "udisksctl", "power-off", "-b", disk != null && !disk.isBlank() ? "/dev/" + disk.trim() : dev);
            return true;
        } catch (Exception e) {
            log.accept("PicoGX : éjection impossible (" + e.getMessage() + ")");
            return false;
        }
    }

    private static boolean exec(Consumer<String> log, String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
            if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroy(); return false; }
            if (!out.isEmpty()) log.accept("  " + out);
            return p.exitValue() == 0;
        } catch (Exception e) {
            return false;
        }
    }

    private static String output(String... cmd) {
        try {
            Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            return p.waitFor(10, TimeUnit.SECONDS) && p.exitValue() == 0 ? out : null;
        } catch (Exception e) {
            return null;
        }
    }
}
