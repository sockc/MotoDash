package com.sockc.motodash

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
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
@OptIn(ExperimentalFoundationApi::class)
@Composable internal fun BatteryPages(modifier:Modifier,pack:String?,selectedPage:Int,scrolls:List<ScrollState>,
    containerColor:Color,onSelect:(Int)->Unit,content:@Composable (Int)->Unit){
    val pages=listOf("详情","BMS日志","电芯分析","容量续航","报警历史","采样日志")
    val page=selectedPage.coerceIn(pages.indices)
    val navigationScroll=rememberScrollState()
    val requests=remember{List(pages.size){BringIntoViewRequester()}}
    LaunchedEffect(pack,page){
        // Wait for the newly selected row item to be placed, including programmatic alarm jumps.
        withFrameNanos { }
        requests[page].bringIntoView()
    }
    Column(modifier){
        Row(Modifier.fillMaxWidth().background(containerColor).horizontalScroll(navigationScroll).selectableGroup()
            .testTag("battery-tab-bar")){
            pages.forEachIndexed{i,name->
                val active=page==i
                Box(Modifier.widthIn(min=70.dp).heightIn(min=48.dp)
                    .bringIntoViewRequester(requests[i]).selectable(selected=active,role=Role.Tab,onClick={onSelect(i)})
                    .testTag("battery-tab-$i")){
                    Text(name,modifier=Modifier.align(Alignment.Center).padding(horizontal=12.dp,vertical=12.dp),
                        fontSize=12.sp,color=if(active)MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    if(active)Box(Modifier.matchParentSize()){
                        Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(3.dp)
                            .padding(horizontal=8.dp).background(MaterialTheme.colorScheme.primary))
                    }
                }
            }
        }
        key(pack,page){
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scrolls[page]).testTag("battery-page-$page"),
                verticalArrangement=Arrangement.spacedBy(6.dp)){content(page)}
        }
    }
}
