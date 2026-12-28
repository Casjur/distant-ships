package io.github.casjur.distantships.server.record;

import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import java.util.Collection;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.annotation.Nullable;

/** Remembers which sub-levels have to be checked, and when. Each one is in here at most once for the same reason. */
final class CheckQueue {
    /** How long after the first change a sub-level is checked, so building does not cause a check for every block. */
    private static final int CHANGE_DELAY_TICKS = 60 * 20;

    /** These have to be checked as soon as possible. */
    private final Set<ServerSubLevel> due = new LinkedHashSet<>();
    /** The changed sub-levels with the tick in which to check them, earliest first. */
    private final Map<ServerSubLevel, Integer> changed = new LinkedHashMap<>();
    /** The same for those that were split or joined, in any order. */
    private final Map<ServerSubLevel, Integer> split = new LinkedHashMap<>();

    void add(ServerSubLevel subLevel) {
        due.add(subLevel);
    }

    void addAll(Collection<ServerSubLevel> subLevels) {
        due.addAll(subLevels);
    }

    /** Has to be called when something changes. If that happened before, this makes no difference. */
    void addChanged(ServerSubLevel subLevel, int now) {
        changed.putIfAbsent(subLevel, now + CHANGE_DELAY_TICKS);
    }

    /**
     * Adds a sub-level that was split or joined, unless it already waits for that.
     *
     * @return the tick in which it is checked
     */
    int addSplit(ServerSubLevel subLevel, int tick) {
        split.putIfAbsent(subLevel, tick);
        return split.get(subLevel);
    }

    void remove(ServerSubLevel subLevel) {
        due.remove(subLevel);
        changed.remove(subLevel);
        split.remove(subLevel);
    }

    /** Has to be called every tick. */
    void update(int now) {
        for (Iterator<Map.Entry<ServerSubLevel, Integer>> iterator = changed.entrySet().iterator();
                iterator.hasNext(); ) {
            Map.Entry<ServerSubLevel, Integer> next = iterator.next();
            if (next.getValue() > now) {
                break;
            }
            due.add(next.getKey());
            iterator.remove();
        }
        if (!split.isEmpty()) {
            List<ServerSubLevel> ready =
                    split.keySet().stream().filter(subLevel -> split.get(subLevel) <= now).toList();
            due.addAll(ready);
            ready.forEach(split::remove);
        }
    }

    /** Takes the next sub-level to check now, or returns null if there is none. */
    @Nullable
    ServerSubLevel poll() {
        Iterator<ServerSubLevel> iterator = due.iterator();
        if (!iterator.hasNext()) {
            return null;
        }
        ServerSubLevel next = iterator.next();
        iterator.remove();
        return next;
    }
}
