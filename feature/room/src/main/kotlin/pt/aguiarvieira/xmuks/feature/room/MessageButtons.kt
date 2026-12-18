package pt.aguiarvieira.xmuks.feature.room

import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.compose.AsyncImagePainter
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import pt.aguiarvieira.xmuks.core.data.commands.BotCommand
import pt.aguiarvieira.xmuks.core.data.commands.CommandParser
import pt.aguiarvieira.xmuks.core.data.timeline.ButtonAction
import pt.aguiarvieira.xmuks.core.data.timeline.ButtonPress
import pt.aguiarvieira.xmuks.core.data.timeline.ButtonStyle
import pt.aguiarvieira.xmuks.core.data.timeline.Limit
import pt.aguiarvieira.xmuks.core.data.timeline.MessageButton
import pt.aguiarvieira.xmuks.core.data.timeline.PressState
import pt.aguiarvieira.xmuks.core.data.timeline.TimelineItem
import pt.aguiarvieira.xmuks.core.data.timeline.pressKey
import pt.aguiarvieira.xmuks.core.data.timeline.rowsOf
import pt.aguiarvieira.xmuks.core.designsystem.theme.statusColors

/** Our button presses on their way, and pressing one. */
class ButtonActions(
    /** By [pressKey]. */
    val presses: Map<String, PressState> = emptyMap(),
    val onPress: (ButtonPress) -> Unit = {},
)

/** A button tapped whose action asks first: a link, a copy, a command's parameters. */
@Stable
internal class ButtonPromptState {
    var tap by mutableStateOf<ButtonTap?>(null)
}

internal data class ButtonTap(
    val message: TimelineItem.Message,
    val button: MessageButton,
)

/**
 * [content] (the bubble) with the message's buttons (MSC4604) under it, as wide as the bubble —
 * or wider, up to the row's width, when they need it.
 */
@Composable
internal fun WithButtons(
    message: TimelineItem.Message,
    resolver: MediaResolver,
    actions: TimelineActions,
    content: @Composable () -> Unit,
) {
    if (message.buttons.isEmpty()) {
        content()
        return
    }
    val rows = remember(message.buttons) { rowsOf(message.buttons) }
    val mine = message.fromMe
    Layout(
        contents = listOf(content, { ButtonRows(message, rows, resolver, actions) }),
    ) { (top, below), constraints ->
        val loose = constraints.copy(minWidth = 0)
        val t = top.map { it.measure(loose) }
        val topWidth = t.maxOfOrNull { it.width } ?: 0
        val gap = BUTTONS_GAP.roundToPx()
        val b =
            below.map {
                val natural = it.maxIntrinsicWidth(Constraints.Infinity)
                val width = maxOf(topWidth, natural).coerceAtMost(loose.maxWidth)
                it.measure(loose.copy(minWidth = width, maxWidth = width))
            }
        val width = maxOf(topWidth, b.maxOfOrNull { it.width } ?: 0)
        val topHeight = t.sumOf { it.height }
        val height = topHeight + gap + b.sumOf { it.height }
        layout(width, height) {
            var y = 0
            (t + b).forEachIndexed { i, p ->
                if (i == t.size) y = topHeight + gap
                p.place(if (mine) width - p.width else 0, y)
                y += p.height
            }
        }
    }
}

@Composable
private fun ButtonRows(
    message: TimelineItem.Message,
    rows: List<List<MessageButton>>,
    resolver: MediaResolver,
    actions: TimelineActions,
) {
    val presses = actions.buttonPresses()
    val onButton = actions.onButton
    Column(verticalArrangement = Arrangement.spacedBy(BUTTONS_GAP)) {
        rows.forEach { row ->
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(BUTTONS_GAP),
                verticalArrangement = Arrangement.spacedBy(BUTTONS_GAP),
            ) {
                row.forEach { button ->
                    ButtonItem(
                        button = button,
                        state = presses[pressKey(message.eventId, button.id)],
                        resolver = resolver,
                        // In a message's history nothing is pressed (MSC4604).
                        enabled = onButton != null,
                        onClick = { onButton?.invoke(message, button) },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/**
 * One button in its MSC4604 style: neutral outlined, primary filled, secondary tonal, success,
 * warning and danger tonal in green, amber and the error colour. Buttons we can't press (not
 * offered to us, turned off, an action we don't know) stay, dimmed: tapping one says why.
 */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun ButtonItem(
    button: MessageButton,
    state: PressState?,
    resolver: MediaResolver,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val usable = button.forMe && button.action != null && button.action !is ButtonAction.Unsupported
    val shapes = ButtonDefaults.shapes()
    val dimmed = modifier.alpha(if (usable || !enabled) 1f else DISABLED_ALPHA)
    val content: @Composable RowScope.() -> Unit = { ButtonContent(button, state, resolver) }
    val colors = MaterialTheme.colorScheme
    val status = statusColors()
    when (button.style) {
        ButtonStyle.Neutral -> {
            OutlinedButton(onClick = onClick, shapes = shapes, modifier = dimmed, enabled = enabled, content = content)
        }

        ButtonStyle.Primary -> {
            Button(onClick = onClick, shapes = shapes, modifier = dimmed, enabled = enabled, content = content)
        }

        ButtonStyle.Secondary -> {
            FilledTonalButton(
                onClick = onClick,
                shapes = shapes,
                modifier = dimmed,
                enabled = enabled,
                content = content
            )
        }

        ButtonStyle.Success, ButtonStyle.Warning, ButtonStyle.Danger -> {
            val (container, onContainer) =
                when (button.style) {
                    ButtonStyle.Success -> status.success.container to status.success.content
                    ButtonStyle.Warning -> status.warning.container to status.warning.content
                    else -> colors.errorContainer to colors.onErrorContainer
                }
            FilledTonalButton(
                onClick = onClick,
                shapes = shapes,
                modifier = dimmed,
                enabled = enabled,
                colors = ButtonDefaults.filledTonalButtonColors(containerColor = container, contentColor = onContainer),
                content = content,
            )
        }
    }
}

/** Its icon (or, while a press is on its way, a loading indicator; a retry once one failed), then its label. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RowScope.ButtonContent(
    button: MessageButton,
    state: PressState?,
    resolver: MediaResolver,
) {
    val iconSize = Modifier.size(ButtonDefaults.IconSize)
    val icon = button.icon
    val hasIcon =
        when {
            state == PressState.Sending -> {
                LoadingIndicator(iconSize, color = LocalContentColor.current)
                true
            }

            state == PressState.Failed -> {
                Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.button_press_failed), iconSize)
                true
            }

            icon != null -> {
                ButtonIcon(icon.emoji, icon.image?.let(resolver::file), iconSize)
                true
            }

            else -> {
                false
            }
        }
    val label = button.label ?: return
    if (hasIcon) Spacer(Modifier.width(ButtonDefaults.IconSpacing))
    Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** The image when it loads; the emoji meanwhile, or instead when there's no image. */
@Composable
private fun ButtonIcon(
    emoji: String?,
    image: String?,
    modifier: Modifier = Modifier,
) {
    var loaded by remember(image) { mutableStateOf(false) }
    Box(modifier, contentAlignment = Alignment.Center) {
        if (emoji != null && !loaded) Text(emoji, style = MaterialTheme.typography.labelLarge, maxLines = 1)
        if (image != null) {
            AsyncImage(
                model = image,
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                onState = { loaded = it is AsyncImagePainter.State.Success },
            )
        }
    }
}

/**
 * A button was tapped: run what it does, or ask first ([prompt]) — or, if it can't be pressed,
 * say why. Commands without parameters go straight out; matrix.to links open in the app.
 */
internal fun tapButton(
    tap: ButtonTap,
    composer: ComposerActions,
    toast: (Int) -> Unit,
    openMatrixLink: (String) -> Unit,
    prompt: (ButtonTap) -> Unit,
) {
    val (message, button) = tap
    when (val action = button.action) {
        null -> {
            toast(R.string.button_turned_off)
        }

        is ButtonAction.Unsupported -> {
            toast(R.string.button_unsupported)
        }

        is ButtonAction.Link -> {
            if (!button.forMe) {
                toast(R.string.button_not_for_you)
            } else if (isMatrixLink(action.url)) {
                openMatrixLink(action.url)
            } else {
                prompt(tap)
            }
        }

        is ButtonAction.Copy -> {
            if (button.forMe) prompt(tap) else toast(R.string.button_not_for_you)
        }

        is ButtonAction.Command -> {
            val limit = if (composer.readOnly) Limit.Preview else composer.permissions.send(action.eventType)
            when {
                !button.forMe -> toast(R.string.button_not_for_you)

                limit != null -> composer.onLimit(limit)

                // Already on its way: one press is enough.
                composer.buttons.presses[pressKey(message.eventId, button.id)] == PressState.Sending -> Unit

                action.command.parameters.isEmpty() -> composer.buttons.onPress(pressOf(tap, action))

                else -> prompt(tap)
            }
        }
    }
}

private fun pressOf(
    tap: ButtonTap,
    action: ButtonAction.Command,
    arguments: JsonObject = JsonObject(emptyMap()),
) = ButtonPress(
    eventId = tap.message.eventId,
    sender = tap.message.sender,
    button = tap.button,
    command = action,
    arguments = arguments,
    threadRoot = tap.message.thread?.eventId,
)

private fun isMatrixLink(url: String) = url.startsWith("matrix:") || url.startsWith("https://matrix.to/#/")

/** What a tapped button asks before acting (MSC4604): the full URL, the text to copy, the command's parameters. */
@Composable
internal fun ButtonDialogs(
    state: ButtonPromptState,
    onPress: (ButtonPress) -> Unit,
) {
    val tap = state.tap ?: return
    val dismiss = { state.tap = null }
    when (val action = tap.button.action) {
        is ButtonAction.Link -> {
            val uriHandler = LocalUriHandler.current
            ConfirmDialog(
                icon = R.drawable.ic_link,
                title = R.string.button_link_title,
                shown = action.url,
                confirm = R.string.button_link_open,
                onConfirm = {
                    dismiss()
                    uriHandler.openUri(action.url)
                },
                onDismiss = dismiss,
            )
        }

        is ButtonAction.Copy -> {
            @Suppress("DEPRECATION") // The suspend Clipboard API needs ClipEntry plumbing for plain text.
            val clipboard = LocalClipboardManager.current
            val context = LocalContext.current
            ConfirmDialog(
                icon = R.drawable.ic_copy,
                title = R.string.button_copy_title,
                shown = action.text,
                confirm = R.string.button_copy,
                onConfirm = {
                    dismiss()
                    clipboard.setText(AnnotatedString(action.text))
                    // Android 13 and later show what was copied themselves.
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                        Toast.makeText(context, R.string.button_copied, Toast.LENGTH_SHORT).show()
                    }
                },
                onDismiss = dismiss,
            )
        }

        is ButtonAction.Command -> {
            ArgumentsDialog(tap, action.command, onSend = { args ->
                dismiss()
                onPress(pressOf(tap, action, args))
            }, onDismiss = dismiss)
        }

        else -> {}
    }
}

/** Shows [shown] in full, selectable, before acting on it. */
@Composable
private fun ConfirmDialog(
    icon: Int,
    title: Int,
    shown: String,
    confirm: Int,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(painterResource(icon), contentDescription = null) },
        title = { Text(stringResource(title)) },
        text = {
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Box(Modifier.verticalScroll(rememberScrollState())) {
                    SelectionContainer {
                        Text(
                            shown,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A command button's parameters (MSC4391), one field each; sending waits until every one fits. */
@Composable
private fun ArgumentsDialog(
    tap: ButtonTap,
    command: BotCommand,
    onSend: (JsonObject) -> Unit,
    onDismiss: () -> Unit,
) {
    val params = command.parameters
    val texts = remember(tap) { mutableStateListOf(*params.map(::initialText).toTypedArray()) }
    val values = params.mapIndexed { i, p -> CommandParser.fieldValue(p, texts[i]) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tap.button.name) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    stringResource(R.string.button_command_to, tap.message.senderName),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                params.forEachIndexed { i, param ->
                    ParameterField(param, texts[i], invalid = texts[i].isNotBlank() && values[i] == null) {
                        texts[i] =
                            it
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val args = params.mapIndexedNotNull { i, p -> values[i]?.let { p.key to it } }.toMap()
                    onSend(JsonObject(args))
                },
                enabled = values.all { it != null },
            ) { Text(stringResource(R.string.button_command_send)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** A switch for a yes/no, chips for a choice of fixed values, else a text field. */
@Composable
private fun ParameterField(
    param: BotCommand.Parameter,
    text: String,
    invalid: Boolean,
    onChange: (String) -> Unit,
) {
    val choices = choicesOf(param.schema)
    val label = param.key + if (param.optional) "" else " *"
    when {
        param.schema == BotCommand.Schema.Primitive("boolean") -> {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(label, style = MaterialTheme.typography.bodyLarge)
                    param.description?.let {
                        Text(
                            it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Switch(checked = text == "true", onCheckedChange = { onChange(it.toString()) })
            }
        }

        choices != null -> {
            Column {
                Text(label, style = MaterialTheme.typography.bodyLarge)
                param.description?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    choices.forEach { choice ->
                        FilterChip(
                            selected = text == choice,
                            onClick = { onChange(if (text == choice && param.optional) "" else choice) },
                            label = { Text(choice) },
                        )
                    }
                }
            }
        }

        else -> {
            val number = param.schema == BotCommand.Schema.Primitive("integer")
            val support = if (invalid) stringResource(R.string.button_parameter_invalid) else param.description
            OutlinedTextField(
                value = text,
                onValueChange = onChange,
                label = { Text(label) },
                supportingText =
                    if (support != null) {
                        { Text(support) }
                    } else {
                        null
                    },
                isError = invalid,
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = if (number) KeyboardType.Number else KeyboardType.Text
                    ),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

/** A choice of fixed values (literals, alone or in a union), as they'd be typed; null for anything else. */
private fun choicesOf(schema: BotCommand.Schema): List<String>? {
    val literals =
        when (schema) {
            is BotCommand.Schema.Literal -> listOf(schema)
            is BotCommand.Schema.Union -> schema.variants.map { it as? BotCommand.Schema.Literal ?: return null }
            else -> return null
        }
    return literals.map { shownText(it.value) ?: return null }
}

private fun shownText(value: JsonElement): String? = (value as? JsonPrimitive)?.contentOrNull

/** What a field starts with: the parameter's default, else nothing (no, for a yes/no). */
private fun initialText(param: BotCommand.Parameter): String =
    param.defaultValue?.let(::shownText)
        ?: if (param.schema == BotCommand.Schema.Primitive("boolean")) "false" else ""

private val BUTTONS_GAP = 4.dp
