package app.maya;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

/**
 * Files and pictures shown under one answer (S2): the same file appears once, whether the reply named it, the agent
 * saved it to Downloads, or both (same name, or the same bytes under another name). Plain Java, tested on the JVM.
 */
final class ReplyFiles {
    private ReplyFiles() {
    }

    static List<String> merge(List<String> named, List<String> saved,
                              Function<String, String> stem, Function<String, String> fingerprint) {
        List<String> out = new ArrayList<>(named == null ? new ArrayList<>() : named);
        if (saved == null || saved.isEmpty()) return out;
        Set<String> names = new HashSet<>();
        Set<String> prints = new HashSet<>();
        for (String id : out) {
            String n = stem == null ? null : stem.apply(id);
            String f = fingerprint == null ? null : fingerprint.apply(id);
            if (n != null) names.add(n);
            if (f != null) prints.add(f);
        }
        for (String id : saved) {
            if (id == null || out.contains(id)) continue;
            String n = stem == null ? null : stem.apply(id);
            String f = fingerprint == null ? null : fingerprint.apply(id);
            if (f != null) {
                // content decides when available: two different screenshots with the same old name both show,
                // and the same file under another name still shows once
                if (prints.contains(f)) continue;
                prints.add(f);
                if (n != null) names.add(n);
                out.add(id);
                continue;
            }
            if (n != null && names.contains(n)) continue;
            if (n != null) names.add(n);
            out.add(id);
        }
        return out;
    }
}
