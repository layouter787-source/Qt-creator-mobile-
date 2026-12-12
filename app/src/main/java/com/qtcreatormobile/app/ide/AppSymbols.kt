package com.qtcreatormobile.app.ide

import com.qtcreatormobile.app.R

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource

/** Google Material Symbols Rounded assets bundled as Android Vector Drawables. */
enum class AppSymbol(@DrawableRes val resourceId: Int) {
    ArrowBack(R.drawable.symbol_arrow_back),
    Add(R.drawable.symbol_add),
    Android(R.drawable.symbol_android),
    CheckCircle(R.drawable.symbol_check_circle),
    Code(R.drawable.symbol_code),
    DataObject(R.drawable.symbol_data_object),
    Delete(R.drawable.symbol_delete),
    FolderOpen(R.drawable.symbol_folder_open),
    Folder(R.drawable.symbol_folder),
    Description(R.drawable.symbol_description),
    SidePanelOpen(R.drawable.symbol_side_panel_open),
    Save(R.drawable.symbol_save),
    Undo(R.drawable.symbol_undo),
    Redo(R.drawable.symbol_redo),
    ChevronRight(R.drawable.symbol_chevron_right),
    ExpandMore(R.drawable.symbol_expand_more),
    Settings(R.drawable.symbol_settings),
    Terminal(R.drawable.symbol_terminal),
    Palette(R.drawable.symbol_palette),
    EditNote(R.drawable.symbol_edit_note),
    Key(R.drawable.symbol_key),
    SmartToy(R.drawable.symbol_smart_toy),
    ReceiptLong(R.drawable.symbol_receipt_long),
    Info(R.drawable.symbol_info),
    Close(R.drawable.symbol_close),
    MoreVert(R.drawable.symbol_more_vert),
    PlayArrow(R.drawable.symbol_play_arrow),
    Send(R.drawable.symbol_send),
    Mic(R.drawable.symbol_mic),
}

/** Single icon component: color and size are controlled by each Material 3 screen. */
@Composable
fun AppIcon(
    symbol: AppSymbol,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    tint: Color? = null,
) {
    Icon(
        painter = painterResource(symbol.resourceId),
        contentDescription = contentDescription,
        modifier = modifier.size(20.dp),
        tint = tint ?: LocalContentColor.current,
    )
}
