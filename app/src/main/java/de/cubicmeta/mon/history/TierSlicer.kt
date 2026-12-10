package de.cubicmeta.mon.history

/**
 * Cuts the interval `[startMs, endMs)` at the bucket boundaries of every tier in [tiers] and
 * calls [block] once per piece with the bucket start and the piece length. Pieces older than a
 * tier's retention are skipped, since they would be pruned right away.
 */
internal inline fun forEachPiece(
    startMs: Long,
    endMs: Long,
    zoneOffsetOf: (Long) -> Long,
    tiers: Iterable<Tier> = Tier.entries,
    block: (tier: Tier, bucketStart: Long, pieceMs: Long) -> Unit,
) {
    for (tier in tiers) {
        val from = tier.retentionMs?.let { maxOf(startMs, endMs - it) } ?: startMs
        var cursor = from
        while (cursor < endMs) {
            val bucketStart = tier.bucketStart(cursor, zoneOffsetOf(cursor))
            val pieceEnd = minOf(endMs, bucketStart + tier.bucketMs)
            block(tier, bucketStart, pieceEnd - cursor)
            cursor = pieceEnd
        }
    }
}
