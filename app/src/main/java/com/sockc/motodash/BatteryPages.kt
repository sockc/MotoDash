package com.sockc.motodash

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** One controlled index, ordinary row/layout (no tab-row subcomposition or saved content wrapper). */
@Composable internal fun BatteryPages(modifier:Modifier,pack:String?,selectedPage:Int,scrolls:List<ScrollState>,
    containerColor:Color,onSelect:(Int)->Unit,subHeader:@Composable (Int)->Unit={},content:@Composable (Int)->Unit){
    val page=selectedPage.coerceIn(0,4)
    Column(modifier){
        BatterySectionTabs(listOf("详情","充电","能量","健康","日志"),page,"battery-tab",containerColor,onSelect)
        subHeader(page)
        key(pack,page){
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scrolls[page]).testTag("battery-page-$page"),
                verticalArrangement=Arrangement.spacedBy(6.dp)){content(page)}
        }
    }
}


@Composable internal fun BatterySectionTabs(pages:List<String>,page:Int,tag:String,containerColor:Color,onSelect:(Int)->Unit){
    Row(Modifier.fillMaxWidth().background(containerColor).selectableGroup().testTag("$tag-bar")){
        pages.forEachIndexed{i,name->
            val active=page==i
            Box(Modifier.weight(1f).heightIn(min=48.dp)
                .selectable(selected=active,role=Role.Tab,onClick={onSelect(i)}).testTag("$tag-$i")){
                Text(name,modifier=Modifier.align(Alignment.Center).padding(horizontal=2.dp,vertical=10.dp),
                    fontSize=13.sp,color=if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                if(active)Box(Modifier.matchParentSize()){
                    Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)
                        .padding(horizontal=4.dp).background(MaterialTheme.colorScheme.primary))
                }
            }
        }
    }
}
