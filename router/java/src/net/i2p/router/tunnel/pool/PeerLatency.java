package net.i2p.router.tunnel.pool;

import java.util.Collection;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.i2p.data.Hash;

/**
 *  Average tunnel test time through each peer, from 1-hop client tunnels.
 *  In-memory only.
 *
 *  @since 0.9.72
 */
class PeerLatency {

    private final Map<Hash, Entry> _peers = new ConcurrentHashMap<Hash, Entry>(64);

    private static final int MAX_PEERS = 1024;
    private static final long EXPIRATION = 60*60*1000L;
    private static final float WEIGHT = 0.25f;

    private static class Entry {
        public final float avg;
        public final long when;
        public Entry(float a, long w) { avg = a; when = w; }
    }

    public void add(Hash peer, long ms, long now) {
        Entry old = _peers.get(peer);
        if (old == null && _peers.size() >= MAX_PEERS)
            expire(now);
        float avg = old != null && !isExpired(old, now) ? old.avg + (WEIGHT * (ms - old.avg)) : ms;
        _peers.put(peer, new Entry(avg, now));
    }

    /**
     *  @return the peer with the lowest average, or the first one without a recent average
     *          so that it gets tested, or null if peers is empty
     */
    public Hash selectFastest(Collection<Hash> peers, long now) {
        Hash rv = null;
        float best = Float.MAX_VALUE;
        for (Hash h : peers) {
            Entry e = _peers.get(h);
            if (e == null || isExpired(e, now))
                return h;
            if (e.avg < best) {
                best = e.avg;
                rv = h;
            }
        }
        return rv;
    }

    private void expire(long now) {
        for (Map.Entry<Hash, Entry> e : _peers.entrySet()) {
            if (isExpired(e.getValue(), now))
                _peers.remove(e.getKey());
        }
        if (_peers.size() >= MAX_PEERS)
            _peers.clear();
    }

    private static boolean isExpired(Entry e, long now) { return now - e.when > EXPIRATION; }
}
