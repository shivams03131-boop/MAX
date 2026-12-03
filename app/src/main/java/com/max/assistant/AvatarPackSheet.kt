package com.max.assistant

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.max.assistant.ui.theme.MaxCyanIris
import com.max.assistant.ui.theme.MaxPrimary
import com.max.assistant.ui.theme.MaxSecondary
import com.max.assistant.ui.theme.MaxStatusPink
import com.max.assistant.ui.theme.MaxSurfaceVariant

/**
 * Displays the original Anime AI Girl concept artwork, current Live2D Cubism .moc3 validation status,
 * exact asset requirements for assets/MaxGirl/, and an optional preview switch between the preserved
 * working Live2D Haru model and the new Silver-White/Red-Eye animated preview.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AvatarPackSheet(
    replacementReport: Live2DModelCatalog.ModelPackReport,
    fallbackReport: Live2DModelCatalog.ModelPackReport,
    previewNewCharacter: Boolean,
    onTogglePreviewNewCharacter: (Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        modifier = Modifier.testTag("avatar_pack_sheet")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 600.dp)
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaxStatusPink,
                        modifier = Modifier.size(22.dp)
                    )
                    Text(
                        text = stringResource(R.string.avatar_pack_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .size(48.dp)
                        .testTag("avatar_pack_close_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = stringResource(R.string.btn_cancel)
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {

            // Honest Live2D status banner
            Surface(
                color = MaxSurfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    Icon(
                        imageVector = if (replacementReport.isValidCubismPack) {
                            Icons.Filled.CheckCircle
                        } else {
                            Icons.Filled.Info
                        },
                        contentDescription = null,
                        tint = if (replacementReport.isValidCubismPack) MaxCyanIris else MaxPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = if (replacementReport.isValidCubismPack) {
                                stringResource(R.string.avatar_pack_active_new)
                            } else {
                                stringResource(R.string.avatar_pack_waiting_moc3)
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (replacementReport.isValidCubismPack) {
                                stringResource(
                                    R.string.avatar_pack_summary_ready,
                                    replacementReport.textureCount,
                                    replacementReport.expressionNames.size,
                                    replacementReport.motionGroups.size
                                )
                            } else {
                                stringResource(
                                    R.string.avatar_pack_fallback_note,
                                    if (fallbackReport.isValidCubismPack) "Haru (.moc3)" else "Canvas"
                                )
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaxSecondary
                        )
                    }
                }
            }

            // Switch between preserved Live2D Cubism engine & new Silver-White/Red-Eye animated preview
            Surface(
                color = MaxSurfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.avatar_preview_toggle_title),
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = stringResource(R.string.avatar_preview_toggle_desc),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaxSecondary
                        )
                    }
                    Switch(
                        checked = previewNewCharacter,
                        onCheckedChange = onTogglePreviewNewCharacter,
                        modifier = Modifier.testTag("avatar_preview_mode_switch")
                    )
                }
            }

            // Original Character Concept Art
            Text(
                text = stringResource(R.string.avatar_concept_art_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaxStatusPink
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = MaxSurfaceVariant,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier
                        .weight(0.95f)
                        .height(210.dp)
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.img_max_girl_fullbody),
                        contentDescription = stringResource(R.string.cd_avatar_concept_portrait),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(6.dp)
                            .testTag("avatar_concept_portrait_image")
                    )
                }
                Image(
                    painter = painterResource(id = R.drawable.img_max_girl_sheet_1796261154751),
                    contentDescription = stringResource(R.string.cd_avatar_expression_sheet),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .weight(1.15f)
                        .height(210.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .testTag("avatar_concept_sheet_image")
                )
            }

            // Exact Live2D Cubism Drop-In Requirements
            Surface(
                color = MaxSurfaceVariant,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = stringResource(R.string.avatar_cubism_spec_title),
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = stringResource(R.string.avatar_cubism_spec_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaxSecondary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.heightIn(min = 48.dp)
                ) {
                    Text(stringResource(R.string.voice_close))
                }
            }
                Spacer(modifier = Modifier.height(10.dp))
            }
        }
    }
}
