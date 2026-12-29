package com.sockc.motodash

import org.junit.Assert.*
import org.junit.Test

class AssetMaintenanceFenceTest {
    @Test fun leaseExcludesConcurrentMaintenanceAndAllowsViewingWithoutConnectionFence(){
        val view=AssetOperationFence.Owner.VIEW
        val backup=AssetOperationFence.Owner.HISTORY_BACKUP
        assertTrue(AssetOperationFence.tryEnter(view))
        try{
            assertTrue(AssetOperationFence.held())
            assertFalse(AssetOperationFence.blocksConnections())
            assertFalse(AssetOperationFence.tryEnter(backup))
        }finally{AssetOperationFence.leave(view)}
        assertTrue(AssetOperationFence.tryEnter(backup))
        try{
            assertTrue(AssetOperationFence.blocksConnections())
            assertFalse(AssetOperationFence.tryEnter(AssetOperationFence.Owner.SWITCH))
            assertFalse(AssetOperationFence.tryEnter(AssetOperationFence.Owner.CONFIG_BACKUP))
        }finally{AssetOperationFence.leave(backup)}
        assertFalse(AssetOperationFence.held())
    }
    @Test fun liveExportsDoNotBlockConnectionsOrAllowConcurrentRestore(){
        for(owner in listOf(AssetOperationFence.Owner.HISTORY_EXPORT,AssetOperationFence.Owner.CONFIG_EXPORT)){
            assertTrue(AssetOperationFence.tryEnter(owner))
            try{
                assertFalse(AssetOperationFence.blocksConnections())
                assertFalse(AssetOperationFence.tryEnter(AssetOperationFence.Owner.SWITCH))
                assertFalse(AssetOperationFence.tryEnter(AssetOperationFence.Owner.HISTORY_BACKUP))
                assertFalse(AssetOperationFence.tryEnter(AssetOperationFence.Owner.CONFIG_BACKUP))
            }finally{AssetOperationFence.leave(owner)}
        }
    }
}
