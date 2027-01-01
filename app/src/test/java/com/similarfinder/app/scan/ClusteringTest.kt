package com.similarfinder.app.scan

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClusteringTest {

    @Test fun preventsFalseChainingBetweenUnrelatedNodes() {
        // 0~1 (96%) و 1~2 (90%) ولكن لا رابط مباشر بين 0 و 2
        val edges = listOf(
            Edge(0, 1, 96, false),
            Edge(1, 2, 90, false)
        )
        val clusters = Clustering.group(3, edges)
        assertEquals(1, clusters.size)
        assertEquals(listOf(0, 1), clusters[0].indices)
        assertEquals(96, clusters[0].minSim)
    }

    @Test fun groupsTrueTriadCliqueTogether() {
        val edges = listOf(
            Edge(0, 1, 95, false),
            Edge(1, 2, 92, false),
            Edge(0, 2, 91, false)
        )
        val clusters = Clustering.group(3, edges)
        assertEquals(1, clusters.size)
        assertEquals(listOf(0, 1, 2), clusters[0].indices)
        assertEquals(91, clusters[0].minSim)
    }

    @Test fun respectsMaxClusterSizeCap() {
        val edges = ArrayList<Edge>()
        for (i in 0 until 10) for (j in i + 1 until 10) edges.add(Edge(i, j, 95, true))
        val clusters = Clustering.group(10, edges, maxSize = 4)
        assertTrue(clusters.all { it.indices.size <= 4 })
        assertTrue(clusters.all { it.allAi })
    }
}
