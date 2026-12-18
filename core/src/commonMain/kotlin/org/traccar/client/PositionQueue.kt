package org.traccar.client

interface PositionQueue {
    suspend fun enqueue(position: Position)
    suspend fun peek(): Position?
    suspend fun peekBatch(limit: Int): List<Position>
    suspend fun removeFirst()
    suspend fun remove(count: Int)
    suspend fun count(): Long
}
