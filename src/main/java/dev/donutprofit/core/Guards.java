package dev.donutprofit.core;

import java.time.Duration;
import java.time.Instant;
import java.util.*;

public final class Guards {
    /** Caps requests per minute and per rolling 30 days. Persist history() between sessions. */
    public static final class RequestBudget {
        private final int perMinute, perMonth;
        private final Deque<Instant> sent = new ArrayDeque<>();

        public RequestBudget(int perMinute, int perMonth, Collection<Instant> history) {
            this.perMinute = perMinute;
            this.perMonth = perMonth;
            history.stream().sorted().forEach(sent::add);
        }

        public synchronized boolean tryAcquire(Instant now) {
            while (!sent.isEmpty() && !sent.peekFirst().isAfter(now.minus(Duration.ofDays(30)))) sent.removeFirst();
            Instant minuteAgo = now.minusSeconds(60);
            if (sent.size() >= perMonth || sent.stream().filter(t -> t.isAfter(minuteAgo)).count() >= perMinute) return false;
            sent.add(now);
            return true;
        }

        public synchronized List<Instant> history() { return List.copyOf(sent); }
    }

    /** One alert per key per cooldown. */
    public static final class Cooldown {
        private final Duration wait;
        private final Map<String, Instant> last = new HashMap<>();

        public Cooldown(Duration wait) { this.wait = wait; }

        public synchronized boolean allow(String key, Instant now) {
            Instant previous = last.get(key);
            if (previous != null && now.isBefore(previous.plus(wait))) return false;
            last.put(key, now);
            return true;
        }
    }
}
