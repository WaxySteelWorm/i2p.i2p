package net.i2p.router.tunnel.pool;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.i2p.I2PAppContext;
import net.i2p.data.Hash;
import net.i2p.util.Log;

/**
 *  Share of client messages sent again, by first peer of 1-hop outbound client tunnels.
 *  In-memory only.
 *
 *  @since 0.9.72
 */
class PeerLoss {

    private final Log _log;
    private final Map<Hash, Entry> _peers = new ConcurrentHashMap<Hash, Entry>(64);
    private long _lastDecay;

    private static final int MAX_PEERS = 1024;
    /** messages needed before a peer is judged */
    private static final int MIN_SENT = 1000;
    private static final long DECAY_INTERVAL = 60*1000L;
    /** halves the counts in about 14 minutes */
    private static final float DECAY = 0.95f;

    private static class Entry {
        public float sent, lost;
    }

    public PeerLoss(I2PAppContext ctx) {
        _log = ctx.logManager().getLog(PeerLoss.class);
    }

    public void sent(Hash peer, long now) {
        Entry e = get(peer, now);
        synchronized (e) { e.sent++; }
    }

    public void lost(Hash peer, long now) {
        Entry e = get(peer, now);
        synchronized (e) { e.lost++; }
    }

    /**
     *  @param maxPercent 0 to disable
     *  @return true if more than this share of recent messages had to be sent again
     */
    public boolean isLossy(Hash peer, int maxPercent) {
        if (maxPercent <= 0)
            return false;
        Entry e = _peers.get(peer);
        if (e == null)
            return false;
        synchronized (e) { return e.sent >= MIN_SENT && e.lost * 100 > e.sent * maxPercent; }
    }

    /**
     *  @return the peers with enough recent messages, of which at most this share had to be sent again
     */
    public List<Hash> getGood(int percent) {
        List<Hash> rv = new ArrayList<Hash>();
        for (Map.Entry<Hash, Entry> me : _peers.entrySet()) {
            Entry e = me.getValue();
            synchronized (e) {
                if (e.sent >= MIN_SENT && e.lost * 100 <= e.sent * percent)
                    rv.add(me.getKey());
            }
        }
        return rv;
    }

    private Entry get(Hash peer, long now) {
        decay(now);
        Entry rv = _peers.get(peer);
        if (rv == null) {
            if (_peers.size() >= MAX_PEERS)
                _peers.clear();
            rv = new Entry();
            Entry old = _peers.putIfAbsent(peer, rv);
            if (old != null)
                rv = old;
        }
        return rv;
    }

    private void decay(long now) {
        synchronized (this) {
            if (now - _lastDecay < DECAY_INTERVAL)
                return;
            _lastDecay = now;
        }
        for (Map.Entry<Hash, Entry> me : _peers.entrySet()) {
            Entry e = me.getValue();
            synchronized (e) {
                if (_log.shouldInfo() && e.sent > 50)
                    _log.info(me.getKey().toBase64().substring(0, 4) + " sent " + (int) e.sent + " again " + (int) (1000 * e.lost / e.sent) + "/1000");
                e.sent *= DECAY;
                e.lost *= DECAY;
                if (e.sent < 1)
                    _peers.remove(me.getKey());
            }
        }
    }
}
