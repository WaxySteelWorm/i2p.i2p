# Outproxy changes

This branch is I2P with changes for our outproxy. The goal is fast downloads, video and page loads for people using it.
Most of these changes are not in upstream I2P. After every I2P release they have to be carried over again, or the outproxy loses them.

- Based on upstream master at 0a90fd578 (2.14.1 plus fixes, 2026-12-21)
- Current version: 9a08fca74 (04a50f2ad plus change 10)
- To list our changes, with `upstream` set to github.com/i2p/i2p.i2p: `git log --no-merges upstream/master..outproxy`

## Overview

| # | Change | Option | Result | Upstream |
|---|---|---|---|---|
| 1 | Use the configured ack delay | `initialAckDelay` | Pages 0.36 s faster for Java clients, 0.56 s for i2pd | Merged on 2026-12-26, [i2p/i2p.i2p#355](https://github.com/i2p/i2p.i2p/pull/355) |
| 2 | Larger window in slow start | `maxSlowStartWindow` | Downloads 1.28x as fast (64 to 128) | Ours, [record](https://github.com/WaxySteelWorm/i2p.i2p/pull/2) |
| 3 | Keep part of the window after loss | `lossWindowPercent` | 1.13x | Ours, [record](https://github.com/WaxySteelWorm/i2p.i2p/pull/5) |
| 4 | Detect lost packets by send time | none, always on | Java 1.09x alone, 1.51x with 5 | Ours, [record](https://github.com/WaxySteelWorm/i2p.i2p/pull/6) |
| 5 | Request an ack for every packet | `requestAcks` | Java 1.24x | Ours, [record](https://github.com/WaxySteelWorm/i2p.i2p/pull/7) |
| 6 | Window above 128 | `maxWindowSize` | i2pd 1.46x, Java 1.21x | Ours |
| 7 | Detect Java clients | none, always on | Needed by 6 and 8 | Ours |
| 8 | Another path after a timeout, Java clients only | `switchPath` | Java 1.19x, stalls over 5 s from 4.2% to 1.5% | Ours |
| 9 | Prefer low-latency first hops | `latencyCandidates` | Pages about 0.15 to 0.3 s faster | Ours |
| 10 | Refresh the leaseset on a schedule | `leaseSetRefresh` | Longest gap 68 s instead of 381 s, but no more clients on the new server: 3 of 44 lookups, 3 of 48 before | Ours |
| 11 | Keep accepting when out of threads | none, always on | The tunnel recovers by itself instead of staying dead | Ours |

Download results for changes 2 to 8 used test data that compresses well, and I2P compresses, so the speeds are too high. With random data, our streaming settings together were 1.70x as fast as stock [1.45, 2.01] for i2pd clients. Change 9 made no difference to downloads. Always test with random data.

Each result was measured on its own against the version without it, except where noted. They don't add up.

## Settings

The changes with an option do nothing until it is set. In the outproxy's tunnel config:

```
option.i2p.streaming.initialAckDelay=20
option.i2p.streaming.maxSlowStartWindow=256
option.i2p.streaming.lossWindowPercent=70
option.i2p.streaming.requestAcks=true
option.i2p.streaming.maxWindowSize=256
option.i2p.streaming.switchPath=true
option.inbound.latencyCandidates=8
option.outbound.latencyCandidates=8
option.inbound.leaseSetRefresh=60
option.i2cp.leaseSetOption.0=aa=bb
```

A stock build ignores options it doesn't know and gives no error. A missing change shows up only as a slower outproxy.

`leaseSetOption.0=aa=bb` is a stock option (2.9.0 or later). It works around a bug in i2pd clients, so keep it. When a client's saved leaseset is about to expire, i2pd reads the new one with the parser for the old leaseset format (`LeaseSetDestination::FindLeaseSet()`, releases 2.20.0 to 3.0.0.1). It takes the byte at offset 679 as the number of leases. If that byte happens to be 1 to 16, the client gets bogus leases that never expire, and can't reach the outproxy until it is restarted. In a test this happened with 1 to 4% of the records, more with more leases. The option adds 8 bytes, so that byte becomes the first byte of a lease's end date, which is always above 16: none of 160,000 records. It means nothing by itself, but it has to be exactly this long. It only fits an Ed25519 key with `leaseSetEncType=6,4`, so work it out again if either changes. No difference in page or download speed. In use since 2026-12-30.

Never set `switchPath` without `maxWindowSize` above 128. The window size is how the code tells the clients apart, so otherwise path switching applies to i2pd clients too and slows them by about 25%.

The rest of the setup uses stock options: 1 hop, 16 tunnels each way plus 4 backup, `i2cp.leaseSetEncType=6,4`, `enableUniqueLocal=true`, and no limits per client: `limitsManuallySet=true` with `maxConnsPerMinute`, `maxConnsPerHour` and `maxConnsPerDay` at 0. One client can be a shared proxy with many users.

Every open connection takes 3 threads in Java. systemd stops a service at 7,956 tasks by default, about 2,600 connections. With no limits per client we hit that on 2026-12-27, and the outproxy was down until the old server took over (see change 11). So the service needs a higher cap, which works without a restart: `systemctl set-property i2p-java.service TasksMax=25000`. Stay below the process limit of the user (`LimitNPROC`, 26523 here). On 2026-12-28 a single client opened about 16,700 requests in just over 3 minutes, up to 4,419 at once. That took 16,449 threads, and pages failed for about 2 minutes. Since then Squid refuses new requests from a client with more than about 1,000 open connections: `acl too_many maxconn 250`, `deny_info TCP_RESET too_many` and `http_access deny too_many`, before the other deny rules for clients. Keep the `deny_info` line: without it Squid leaves each refused connection open for 2 minutes, and a client that keeps retrying piled up 5,900 of them and 13,000 threads. Squid counts per worker, and we run 4 workers, so change the number if `workers` changes. The router itself still has no limit per client.

Set the router's bandwidth to 30000 KB/s in and out on the console's bandwidth page. With 55000 as the burst rate and no burst size set, the burst size overflows to a negative number. After a burst of traffic the router then sends nothing for 51 seconds. This happened on 2026-12-27. Upstream has the same bug, in `FIFOBandwidthRefiller.updateOutboundPeak()`. Outbound is capped at 16384 KB/s in the code, so a higher value gains nothing.

Don't edit this tunnel in the console. Saving there removes `maxWindowSize` and limits everyone together to 50 connections a minute.

## The changes

Streaming classes are in `apps/streaming/java/src/net/i2p/client/streaming/impl/`, tunnel classes in `router/java/src/net/i2p/router/tunnel/pool/`.

### 1. Use the configured ack delay
Commit b220e21dd. `ConnectionOptions.update()`.
Upstream ignores `initialAckDelay` on incoming connections and always waits up to 500 ms. One line copies the option.
Once upstream has it, drop ours and keep the setting.

### 2 and 3. Window in slow start and after loss
Commit 149024c8e. `Connection`, `ConnectionOptions`.
Upstream limits the window to 64 in slow start and after loss, which is too low for I2P's round trip times. `maxSlowStartWindow` raises that limit, up to `maxWindowSize`. `lossWindowPercent` keeps at least that share of the window after a loss.
`getSSThreshAfterLoss()` replaces upstream's calculation in two places: the retransmit timer and the fast retransmit. If upstream changes its congestion control, look here first.

### 4. Detect lost packets by send time
Commit c72395faa. `Connection.resendLost()`, `PacketLocal.isLost()` and `fastRetransmit()`.
When a packet is acked, packets sent well before it are treated as lost and sent again. This is similar to RFC 8985. Upstream needs three NACKs, and does it only once per packet. Java clients send few acks, so they waited for the timer.

### 5. Request an ack for every packet
Commit 950abe066. `Connection`, `ConnectionOptions`.
Asks the client to ack without delay. Three places set `FLAG_DELAY_REQUESTED`: first send, timer resend and fast resend. The cost is more ack traffic.

### 6. Window above 128
Commits 92a80540e and 0a0684b48. `Connection.setChoked()`, `TCBShare`, `ConnectionManager`.
i2pd accepts about 256 packets, Java accepts 128. We start at the configured maximum and go back to 128 if the client chokes us. `TCBShare` remembers those clients while they are active.
`ConnectionOptions.setMaxWindowSize()` allows up to 256. That limit is upstream's.

### 7. Detect Java clients
Commit 04a50f2ad. `ConnectionPacketHandler`, `Connection.limitWindow()`.
In an ack without data, i2pd sends a resend delay of 0 and Java sends 1. A client that sends more than 0 gets the 128 window from its first ack.
Only plain acks can be used: i2pd's SYN and data packets carry other values. An earlier version used the SYN, took i2pd for Java and slowed i2pd clients to 1.72 Mbit/s.
This depends on how both routers behave today, so check it after a release of either one.

### 8. Another path after a timeout
Commits 3d1b920a8 and 504b78c27. `Connection`, `PacketQueue`, `SendMessageOptions`, `OutboundClientMessageOneShotJob`.
The router keeps one outbound tunnel and lease per client for about 10 minutes, even when that path is bad. After a retransmission timeout, streaming asks the router for another one.
The request uses bit 0x0800 in the I2CP send flags. If upstream starts using that bit, move ours.
Only for clients with a window of 128 or less, meaning Java. i2pd downloads were 0.74 times as fast with it.

### 9. Prefer low-latency first hops
Commit c99020080. `PeerLatency` (new), `ClientPeerSelector`, `TestJob`, `TunnelPool`, `TunnelPoolManager`.
Takes that many fast peers and uses the one with the lowest average tunnel test time. 1-hop client tunnels only.
This makes peer choice more predictable. That is fine for a public outproxy, but not for a normal user's router.

### 10. Refresh the leaseset on a schedule
Commit 9a08fca74. `ClientConnectionRunner`, `TunnelPool`.
For running the outproxy's key on two servers. Floodfills keep the newest leaseset, so the server that publishes most recently gets the new clients. Java only published when its tunnels changed, which left gaps of 6 to 7 minutes, and i2pd took over in between.
It does not give an even split. An i2pd server publishes up to every 20 seconds as its tunnels change, and Java at most every 60. Don't lower that: floodfills only flood 3 updates per key in 90 seconds.
The option is in seconds and needs LS2. The router checks every 10 seconds, so the real interval is a little longer. Not needed when only one server has the key.

### 11. Keep accepting when out of threads
`I2PTunnelServer.run()` and `blockingHandle()`.
When a thread can't be started, Java throws an `OutOfMemoryError`. Upstream doesn't catch it there, so the thread that accepts connections ends. The router keeps publishing the address and the console still shows the tunnel as running, but nobody can connect. Now that one connection is reset and the tunnel keeps accepting.
Tested with a cap of 120 threads: the old code stopped for good, the new code accepted again once threads were free.

## After a new I2P release

The outproxy's router has updates turned off (`router.updateDisabled=true`), because an update would replace our build. Security fixes therefore only arrive when we do this:

1. Fetch upstream and merge the release into a new branch made from `outproxy`.
2. For each change above, check whether upstream now has it or has changed the same code. A merge without conflicts is not proof. Drop what upstream has.
3. Build `i2p.jar`, `router.jar`, `streaming.jar` and `i2ptunnel.jar` together. Change 8 touches the first three, so never mix versions.
4. Run the existing streaming tests.
5. Check that the options made it into the build. Each command should print 1 or more:
   ```
   unzip -p streaming.jar net/i2p/client/streaming/impl/ConnectionOptions.class | grep -ac 'maxSlowStartWindow\|lossWindowPercent\|requestAcks\|switchPath'
   unzip -p router.jar net/i2p/router/tunnel/pool/ClientPeerSelector.class | grep -ac latencyCandidates
   unzip -l router.jar | grep -c PeerLatency
   unzip -p router.jar net/i2p/router/client/ClientConnectionRunner.class | grep -ac leaseSetRefresh
   ```
6. Install it on a test router and measure downloads with both Java and i2pd clients. Compare with the numbers below.
7. Check client detection. With info logging for `net.i2p.client.streaming.impl.Connection`, "Limiting window on" should appear for Java clients and not for i2pd clients. Turn that logging off afterwards.
8. Keep the old jars, then install at a quiet time. Clients can see failures for 7 to 10 minutes after a router restart.
9. Update the base, version and results in this file.

The current build is the 2.14.1 release with our classes replaced in the four jars. The streaming jar was built completely from this branch.

## Results to compare with

04a50f2ad, 2026-12-26, one hour of downloads, then 300 users at once. Test clients ran on the same server as the outproxy, so a user's own connection is not included.

| | i2pd clients | Java clients |
|---|---|---|
| Average speed | 2.90 Mbit/s | 2.71 Mbit/s |
| Plays 480p / 720p / 1080p without stalling | 79 / 50 / 22% | 90 / 59 / 7% |
| Stalled over 5 s | 2% | under 1% |

New page 1.96 s, reused connection 0.61 s (medians). With 300 users, 0.4% of requests failed.
Speeds change with the network over the day, so compare builds side by side, with separate test clients for each.

## Tried and dropped

- Two paths at once for one download: the test build was unreliable.
- Path switching for i2pd clients: 0.74 times as fast.
- Path switching only after repeated loss: less gain for Java than after every timeout, and still slower for i2pd.
- Keeping 90% of the window after loss: no clear gain over 70%.
- Pacing alone, zero-hop tunnels and older encryption: no gain worth keeping.
- Not asking peers for a bandwidth allowance: 1.00x [0.74, 1.39] with random data.
- Preferring outbound peers that lose little (946bec3a9, removed): 1.26x [1.07, 1.48] with 8 outbound tunnels, but 0.90x [0.71, 1.11] with the 16 we use, because most went to the same peer. With at most 2 tunnels per peer it was 1.05x [0.89, 1.26]. Test with the live tunnel count.
- TCP BBR on the server instead of cubic: 0.97 times as fast [0.88, 1.07] in 1,744 downloads, no gain.
