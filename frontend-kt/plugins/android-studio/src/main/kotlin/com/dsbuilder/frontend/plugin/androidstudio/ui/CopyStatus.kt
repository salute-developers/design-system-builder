package com.dsbuilder.frontend.plugin.androidstudio.ui

import com.sdds.serv.styles.basicbutton.BasicButtonStyles
import com.sdds.serv.styles.iconbutton.IconButtonStyles

internal enum class CopyStatus(
    val label: String,
    val iconStyle: IconButtonStyles,
    val buttonStyle: BasicButtonStyles,
) {
    IDLE("", IconButtonStyles.IconButtonSSecondary, BasicButtonStyles.BasicButtonSSecondary),
    LOADING("Загрузка…", IconButtonStyles.IconButtonSSecondary, BasicButtonStyles.BasicButtonSSecondary),
    COPIED("Скопировано", IconButtonStyles.IconButtonSPositive, BasicButtonStyles.BasicButtonSPositive),
    UNAVAILABLE("Нет ссылки", IconButtonStyles.IconButtonSNegative, BasicButtonStyles.BasicButtonSNegative),
    FAILED("Ошибка", IconButtonStyles.IconButtonSNegative, BasicButtonStyles.BasicButtonSNegative),
}
