package com.randomphoto.app.ui
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.randomphoto.app.R
@Composable
fun GroupsScreen(
    vm: AppViewModel,
    listState: LazyListState,
    onSelectRoving: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenPending: () -> Unit,
    onOpenGroup: (title: String, photoIds: List<Long>) -> Unit,
) {
    val state by vm.groupsState.collectAsState()
    val pendingCount by vm.pendingCount.collectAsState()
    Box(modifier = Modifier.fillMaxSize().background(AppColors.Background)) {
        Column(modifier = Modifier.fillMaxSize().statusBarsPadding()) {
            Spacer(Modifier.height(56.dp))
            when {
                state.indexing -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("整理中", style = AppTextStyles.Secondary)
                }
                state.groups.isEmpty() -> EmptyState(
                    R.drawable.ic_image, "还没有拾忆", "至少 3 张带有相同月份与地点的照片，才会组成一组回忆。",
                ) {}
                else -> LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 26.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(state.groups, key = { it.title }) { group ->
                        val count = group.photoIds.size
                        Box(
                            modifier = Modifier.fillMaxWidth().height(166.dp).clip(RoundedCornerShape(8.dp)).background(AppColors.Surface)
                                .semantics { contentDescription = "${group.title}，$count 张" }
                                .clickable { onOpenGroup(group.title, group.photoIds) },
                        ) {
                            group.cover?.let { PhotoThumbnail(it, Modifier.fillMaxSize()) }
                            Box(
                                modifier = Modifier.matchParentSize().background(
                                    Brush.verticalGradient(0.34f to Color.Transparent, 1f to Color(0xC2000000))
                                ),
                            )
                            Row(
                                modifier = Modifier.align(Alignment.BottomStart).fillMaxWidth().padding(start = 15.dp, end = 15.dp, bottom = 13.dp),
                                verticalAlignment = Alignment.Bottom,
                            ) {
                                Text(
                                    group.title,
                                    style = TextStyle(fontSize = 19.sp, lineHeight = 25.sp, fontWeight = FontWeight(680), color = Color.White),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(12.dp))
                                Box(
                                    modifier = Modifier.clip(CircleShape).background(Color(0xB3000000)).padding(horizontal = 8.dp, vertical = 5.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        "$count 张",
                                        style = TextStyle(
                                            fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight(650),
                                            color = Color.White, fontFeatureSettings = "tnum",
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        ModeTopBar(
            groupsSelected = true,
            pendingCount = pendingCount,
            onSelectRoving = onSelectRoving,
            onSelectGroups = {},
            onOpenSettings = onOpenSettings,
            onOpenPending = onOpenPending,
            modifier = Modifier.align(Alignment.TopCenter),
        )
    }
}
