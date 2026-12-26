package com.sockc.motodash

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** A single explicit page index drives both selection and content. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun BatteryPages(modifier:Modifier,pack:String?,selectedPage:Int,scrolls:List<ScrollState>,
    containerColor:Color,onSelect:(Int)->Unit,content:@Composable (Int)->Unit){
    val pages=listOf("详情","BMS日志","电芯分析","容量续航","报警历史","采样日志")
    val page=selectedPage.coerceIn(pages.indices)
    Column(modifier){
        ScrollableTabRow(selectedTabIndex=page,containerColor=containerColor,edgePadding=0.dp){
            pages.forEachIndexed{i,name->
                Tab(selected=page==i,onClick={onSelect(i)},modifier=Modifier.testTag("battery-tab-$i"),text={Text(name,fontSize=12.sp)})
            }
        }
        key(pack,page){
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scrolls[page]).testTag("battery-page-$page"),
                verticalArrangement=Arrangement.spacedBy(6.dp)){content(page)}
        }
    }
}
