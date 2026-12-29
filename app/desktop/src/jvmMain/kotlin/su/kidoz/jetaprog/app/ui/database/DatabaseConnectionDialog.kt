package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import su.kidoz.jetaprog.app.database.ConnectionTestState
import su.kidoz.jetaprog.app.database.DatabaseIntent
import su.kidoz.jetaprog.app.database.DatabaseState
import su.kidoz.jetaprog.app.database.PendingPasswordPrompt
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.HorizontalSplitter
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.dialogs.IntelliJDialog
import su.kidoz.jetaprog.app.ui.theme.Dimensions
import su.kidoz.jetaprog.app.ui.theme.JetaProgFonts
import su.kidoz.jetaprog.app.ui.theme.LocalIntelliJColors
import su.kidoz.jetaprog.app.ui.theme.Spacing
import su.kidoz.jetaprog.database.DatabaseConnectionProfile
import su.kidoz.jetaprog.database.DatabaseCredential
import su.kidoz.jetaprog.database.DatabaseDialect
import su.kidoz.jetaprog.database.DatabaseProfileField
import su.kidoz.jetaprog.database.DatabaseSslMode

@Composable
internal fun DatabaseConnectionDialog(
    initialProfile: DatabaseConnectionProfile,
    isNew: Boolean,
    hasStoredCredential: Boolean,
    testState: ConnectionTestState,
    onTestConnection: (DatabaseConnectionProfile, DatabaseCredential?, Boolean) -> Unit,
    onClearTestState: () -> Unit,
    onSave: (DatabaseConnectionProfile, DatabaseCredential?, Boolean) -> Unit,
    onDismiss: () -> Unit,
    testing: Boolean = testState is ConnectionTestState.Testing,
) {
    var profile by remember(initialProfile.id) { mutableStateOf(initialProfile) }
    var portText by remember(initialProfile.id) { mutableStateOf(initialProfile.port.toString()) }
    var timeoutText by remember(initialProfile.id) { mutableStateOf(initialProfile.connectTimeoutSeconds.toString()) }
    var password by remember(initialProfile.id) { mutableStateOf("") }
    var showPassword by remember(initialProfile.id) { mutableStateOf(false) }
    var clearStoredPassword by remember(initialProfile.id) { mutableStateOf(false) }
    var showValidation by remember(initialProfile.id) { mutableStateOf(false) }
    var touchedFields by remember(initialProfile.id) { mutableStateOf(emptySet<DatabaseProfileField>()) }

    val parsedPort = portText.trim().toIntOrNull()
    val parsedTimeout = timeoutText.trim().toIntOrNull()
    val draftProfile =
        profile.copy(
            name = profile.name.trim(),
            host = profile.host.trim(),
            port = parsedPort ?: -1,
            catalog = profile.catalog.trim(),
            database = profile.database.trim(),
            defaultSchema = profile.defaultSchema.trim(),
            username = profile.username.trim(),
            authSource = profile.authSource.trim(),
            connectTimeoutSeconds = parsedTimeout ?: -1,
        )
    val fieldErrors = draftProfile.fieldValidationErrors()
    val effectiveCredential = password.takeIf { it.isNotEmpty() }?.let(DatabaseCredential::fromPassword)

    fun fieldError(field: DatabaseProfileField): String? =
        if (showValidation || field in touchedFields) fieldErrors[field] else null

    fun markEdited(field: DatabaseProfileField) {
        touchedFields = touchedFields + field
        onClearTestState()
    }

    IntelliJDialog(
        onDismissRequest = onDismiss,
        minWidth = Dimensions.databaseConnectionDialogMinWidth.dp,
        maxWidth = Dimensions.databaseConnectionDialogMaxWidth.dp,
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .padding(Spacing.lg.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
        ) {
            Text(
                text = if (isNew) "New database connection" else "Edit database connection",
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )

            Column(
                modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
            ) {
                Text("Destination", color = LocalIntelliJColors.current.textPrimary, fontWeight = FontWeight.Medium)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                    IntelliJDropdown(
                        label = "Database engine",
                        selectedItem = profile.dialect,
                        items = DatabaseDialect.entries,
                        itemToString = { it.displayName },
                        onItemSelected = { dialect ->
                            if (profile.dialect != dialect) {
                                profile = profile.withDialect(dialect, parsedPort)
                                password = ""
                                clearStoredPassword = hasStoredCredential && dialect != initialProfile.dialect
                                portText = profile.port.toString()
                                onClearTestState()
                            }
                        },
                        modifier = Modifier.weight(1f),
                    )
                    IntelliJTextField(
                        value = profile.name,
                        onValueChange = {
                            profile = profile.copy(name = it)
                            markEdited(DatabaseProfileField.NAME)
                        },
                        label = "Connection name",
                        placeholder = "e.g. Local ${profile.dialect.displayName}",
                        error = fieldError(DatabaseProfileField.NAME),
                        modifier = Modifier.weight(1f),
                    )
                }

                if (profile.dialect != DatabaseDialect.SQLITE) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                        IntelliJTextField(
                            value = profile.host,
                            onValueChange = {
                                profile = profile.copy(host = it)
                                markEdited(DatabaseProfileField.HOST)
                            },
                            label = "Host",
                            placeholder = "localhost",
                            error = fieldError(DatabaseProfileField.HOST),
                            modifier = Modifier.weight(1f),
                        )
                        IntelliJTextField(
                            value = portText,
                            onValueChange = { input ->
                                if (input.length <= MAX_PORT_DIGITS && input.all(Char::isDigit)) {
                                    portText = input
                                    markEdited(DatabaseProfileField.PORT)
                                }
                            },
                            label = if (profile.dialect == DatabaseDialect.STARROCKS) "FE Port" else "Port",
                            placeholder = profile.dialect.defaultPort.toString(),
                            error = fieldError(DatabaseProfileField.PORT),
                            modifier = Modifier.width(Dimensions.databasePortFieldWidth.dp),
                        )
                    }
                }
                if (profile.dialect == DatabaseDialect.STARROCKS) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                        IntelliJTextField(
                            value = profile.catalog,
                            onValueChange = {
                                profile = profile.copy(catalog = it)
                                markEdited(DatabaseProfileField.CATALOG)
                            },
                            label = "Catalog",
                            placeholder = DatabaseConnectionProfile.DEFAULT_STARROCKS_CATALOG,
                            error = fieldError(DatabaseProfileField.CATALOG),
                            modifier = Modifier.weight(1f),
                        )
                        IntelliJTextField(
                            value = profile.database,
                            onValueChange = {
                                profile = profile.copy(database = it)
                                markEdited(DatabaseProfileField.DATABASE)
                            },
                            label = "Database (optional)",
                            placeholder = "Browse all in catalog",
                            error = fieldError(DatabaseProfileField.DATABASE),
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Text(
                        text = "StarRocks connects over the FE MySQL protocol port (default 9030, not HTTP 8030).",
                        color = LocalIntelliJColors.current.textMuted,
                        fontSize = 11.sp,
                    )
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                        IntelliJTextField(
                            value = profile.database,
                            onValueChange = {
                                profile = profile.copy(database = it)
                                markEdited(DatabaseProfileField.DATABASE)
                            },
                            label =
                                when (profile.dialect) {
                                    DatabaseDialect.ORACLE -> "Service name"
                                    DatabaseDialect.SQLITE -> "Existing SQLite file · absolute path"
                                    DatabaseDialect.REDIS -> "Database index"
                                    else -> "Database"
                                },
                            placeholder = profile.dialect.defaultDatabase,
                            error = fieldError(DatabaseProfileField.DATABASE),
                            modifier = Modifier.weight(1f),
                        )
                        if (profile.dialect == DatabaseDialect.MONGODB) {
                            IntelliJTextField(
                                value = profile.authSource,
                                onValueChange = {
                                    profile = profile.copy(authSource = it)
                                    markEdited(DatabaseProfileField.AUTH_SOURCE)
                                },
                                label = "Authentication database",
                                placeholder = "admin",
                                error = fieldError(DatabaseProfileField.AUTH_SOURCE),
                                modifier = Modifier.weight(1f),
                            )
                        } else if (profile.dialect == DatabaseDialect.POSTGRESQL) {
                            IntelliJTextField(
                                value = profile.defaultSchema,
                                onValueChange = {
                                    profile = profile.copy(defaultSchema = it)
                                    markEdited(DatabaseProfileField.DEFAULT_SCHEMA)
                                },
                                label = "Default schema (optional)",
                                placeholder = "public",
                                error = fieldError(DatabaseProfileField.DEFAULT_SCHEMA),
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                if (profile.dialect != DatabaseDialect.SQLITE) {
                    Text("Access", color = LocalIntelliJColors.current.textPrimary, fontWeight = FontWeight.Medium)
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                        IntelliJTextField(
                            value = profile.username,
                            onValueChange = {
                                profile = profile.copy(username = it)
                                markEdited(DatabaseProfileField.USERNAME)
                            },
                            label = "Username",
                            placeholder =
                                when (profile.dialect) {
                                    DatabaseDialect.STARROCKS -> "root"
                                    DatabaseDialect.POSTGRESQL -> "postgres"
                                    DatabaseDialect.CLICKHOUSE -> "default"
                                    else -> if (profile.dialect.isSql) "Required" else "Optional"
                                },
                            error = fieldError(DatabaseProfileField.USERNAME),
                            modifier = Modifier.weight(1f),
                        )
                        @Suppress("DEPRECATION")
                        IntelliJTextField(
                            value = password,
                            onValueChange = {
                                password = it
                                if (it.isNotEmpty()) clearStoredPassword = false
                                onClearTestState()
                            },
                            label = "Password",
                            placeholder =
                                when {
                                    !isNew && hasStoredCredential && !clearStoredPassword -> "Saved for session"
                                    profile.dialect == DatabaseDialect.STARROCKS -> "Empty password"
                                    else -> "Optional"
                                },
                            visualTransformation =
                                if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingContent = {
                                Icon(
                                    imageVector =
                                        if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                    contentDescription = if (showPassword) "Hide password" else "Show password",
                                    tint = LocalIntelliJColors.current.textSecondary,
                                    modifier =
                                        Modifier
                                            .size(Dimensions.iconMd.dp)
                                            .clickable { showPassword = !showPassword },
                                )
                            },
                            modifier = Modifier.weight(1f),
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Passwords are kept in memory for this session only.",
                            color = LocalIntelliJColors.current.textSecondary,
                            fontSize = 11.sp,
                            modifier = Modifier.weight(1f),
                        )
                        if (!isNew && hasStoredCredential && password.isEmpty()) {
                            IntelliJCheckbox(
                                checked = clearStoredPassword,
                                onCheckedChange = {
                                    clearStoredPassword = it
                                    onClearTestState()
                                },
                                label = "Use empty password",
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        verticalAlignment = Alignment.Bottom,
                    ) {
                        IntelliJDropdown(
                            selectedItem = profile.sslMode,
                            items = profile.dialect.sslModes,
                            onItemSelected = {
                                profile = profile.copy(sslMode = it)
                                onClearTestState()
                            },
                            label = "TLS / SSL mode",
                            itemToString = { it.displayName },
                            modifier = Modifier.weight(1f),
                        )
                        IntelliJTextField(
                            value = timeoutText,
                            onValueChange = { input ->
                                if (input.length <= MAX_TIMEOUT_DIGITS && input.all(Char::isDigit)) {
                                    timeoutText = input
                                    markEdited(DatabaseProfileField.CONNECT_TIMEOUT)
                                }
                            },
                            label = "Timeout (s)",
                            placeholder = "10",
                            error = fieldError(DatabaseProfileField.CONNECT_TIMEOUT),
                            modifier = Modifier.width(Dimensions.databaseTimeoutFieldWidth.dp),
                        )
                    }
                }
                IntelliJCheckbox(
                    checked = profile.readOnly,
                    onCheckedChange = {
                        profile = profile.copy(readOnly = it)
                        onClearTestState()
                    },
                    label = if (profile.dialect.isSql) "Request read-only access from driver" else "Read-only session",
                )

                IntelliJCheckbox(
                    checked = profile.production,
                    onCheckedChange = {
                        profile = profile.copy(production = it)
                        onClearTestState()
                    },
                    label = "Production · review every console run",
                )

                if (profile.dialect != DatabaseDialect.SQLITE) {
                    Text("Discovery", color = LocalIntelliJColors.current.textPrimary, fontWeight = FontWeight.Medium)
                    if (profile.dialect.isSql) {
                        var scope by remember(initialProfile, profile.dialect) {
                            mutableStateOf(profile.includedSchemas.joinToString(", "))
                        }
                        IntelliJTextField(
                            value = scope,
                            onValueChange = { input ->
                                scope = input
                                profile =
                                    profile.copy(
                                        includedSchemas =
                                            input
                                                .split(',')
                                                .map { it.trim() }
                                                .filter { it.isNotEmpty() }
                                                .toSet(),
                                    )
                                onClearTestState()
                            },
                            label =
                                if (profile.dialect.hasSchemas) {
                                    "Schemas to load"
                                } else {
                                    "Databases to load"
                                },
                            placeholder =
                                when (profile.dialect) {
                                    DatabaseDialect.ORACLE -> "Exact owners · empty for the login schema"
                                    DatabaseDialect.CLICKHOUSE -> "Leave empty to load the configured database"
                                    else -> "Comma-separated names · empty for all eligible"
                                },
                        )
                    } else {
                        val objects = if (profile.dialect == DatabaseDialect.REDIS) "keys" else "collections"
                        Text("Load up to 500 $objects on demand.", color = LocalIntelliJColors.current.textSecondary)
                    }
                }
                val target = draftProfile.copy(port = parsedPort ?: profile.dialect.defaultPort)
                val previewUrl = if (profile.dialect.isSql) target.jdbcUrl() else target.targetSummary()
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                            .background(LocalIntelliJColors.current.inputBackground)
                            .border(
                                Dimensions.editorGuideWidth.dp,
                                LocalIntelliJColors.current.divider,
                                RoundedCornerShape(Dimensions.cornerRadiusSmall.dp),
                            ).padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                ) {
                    Text(
                        text = previewUrl,
                        color = LocalIntelliJColors.current.textSecondary,
                        fontSize = 11.sp,
                        fontFamily = JetaProgFonts.codeFont,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                // In-dialog test feedback banner
                ConnectionTestBanner(testState = testState)
            }

            HorizontalSplitter()

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IntelliJButton(
                    text = if (testing) "Testing…" else "Test connection",
                    onClick = {
                        showValidation = true
                        if (fieldErrors.isEmpty()) {
                            onTestConnection(draftProfile, effectiveCredential, clearStoredPassword)
                        }
                    },
                    enabled = !testing,
                )
                Spacer(modifier = Modifier.weight(1f))
                IntelliJButton(text = "Cancel", onClick = onDismiss)
                IntelliJButton(
                    text = "Save",
                    onClick = {
                        showValidation = true
                        if (fieldErrors.isEmpty()) {
                            onSave(draftProfile, effectiveCredential, clearStoredPassword)
                        }
                    },
                    style = ButtonStyle.PRIMARY,
                    enabled = !showValidation || fieldErrors.isEmpty(),
                )
            }
        }
    }
}

@Composable
private fun ConnectionTestBanner(testState: ConnectionTestState) {
    when (testState) {
        ConnectionTestState.Idle -> {}

        ConnectionTestState.Testing -> {
            Text(
                text = "Testing connection…",
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 11.sp,
            )
        }

        is ConnectionTestState.Success -> {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                        .background(LocalIntelliJColors.current.successMuted)
                        .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = LocalIntelliJColors.current.success,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
                Text(
                    text =
                        "Test passed · ${testState.target} · " +
                            "${testState.info.productName} ${testState.info.productVersion}",
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 11.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        is ConnectionTestState.Failure -> {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(Dimensions.cornerRadiusSmall.dp))
                        .background(LocalIntelliJColors.current.errorMuted)
                        .padding(horizontal = Spacing.sm.dp, vertical = Spacing.xs.dp),
                horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(
                    imageVector = Icons.Default.Error,
                    contentDescription = null,
                    tint = LocalIntelliJColors.current.error,
                    modifier = Modifier.size(Dimensions.iconSm.dp),
                )
                Text(
                    text = testState.message,
                    color = LocalIntelliJColors.current.textPrimary,
                    fontSize = 11.sp,
                )
            }
        }
    }
}

/**
 * Session-level host for the on-demand database password prompt.
 *
 * The main screen mounts it next to the other session dialogs, so the prompt still opens when a
 * query fails authentication from a console tab while the Database tool window is hidden.
 */
@Composable
internal fun DatabasePasswordPromptHost(
    state: DatabaseState,
    dispatch: (DatabaseIntent) -> Unit,
) {
    state.pendingPasswordPrompt?.let { prompt ->
        DatabasePasswordDialog(
            prompt = prompt,
            onSubmit = { credential ->
                dispatch(DatabaseIntent.SubmitSessionPassword(prompt.profileId, credential))
            },
            onDismiss = { dispatch(DatabaseIntent.DismissPasswordPrompt) },
        )
    }
}

@Composable
private fun DatabasePasswordDialog(
    prompt: PendingPasswordPrompt,
    onSubmit: (DatabaseCredential) -> Unit,
    onDismiss: () -> Unit,
) {
    var password by remember(prompt.profileId) { mutableStateOf("") }
    var showPassword by remember(prompt.profileId) { mutableStateOf(false) }

    IntelliJDialog(
        onDismissRequest = onDismiss,
        minWidth = Dimensions.databasePasswordDialogWidth.dp,
        maxWidth = Dimensions.databasePasswordDialogWidth.dp,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(Spacing.lg.dp),
            verticalArrangement = Arrangement.spacedBy(Spacing.md.dp),
        ) {
            Text(
                text = "Database password · ${prompt.profileName}",
                color = LocalIntelliJColors.current.textPrimary,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
            )
            Text(
                text =
                    prompt.reason
                        ?: "Enter the session password for this ${prompt.dialect.displayName} connection.",
                color = LocalIntelliJColors.current.textSecondary,
                fontSize = 12.sp,
            )
            @Suppress("DEPRECATION")
            IntelliJTextField(
                value = password,
                onValueChange = { password = it },
                label = "Password",
                placeholder = "Session password",
                visualTransformation =
                    if (showPassword) VisualTransformation.None else PasswordVisualTransformation(),
                trailingContent = {
                    Icon(
                        imageVector = if (showPassword) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                        contentDescription = if (showPassword) "Hide password" else "Show password",
                        tint = LocalIntelliJColors.current.textSecondary,
                        modifier =
                            Modifier
                                .size(Dimensions.iconMd.dp)
                                .clickable { showPassword = !showPassword },
                    )
                },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp, Alignment.End),
            ) {
                IntelliJButton(text = "Cancel", onClick = onDismiss)
                IntelliJButton(
                    text = "Connect",
                    onClick = { onSubmit(DatabaseCredential.fromPassword(password)) },
                    style = ButtonStyle.PRIMARY,
                )
            }
        }
    }
}

/** Carries user-entered connection details across engines and replaces the previous engine's defaults. */
private fun DatabaseConnectionProfile.withDialect(
    next: DatabaseDialect,
    enteredPort: Int?,
): DatabaseConnectionProfile =
    copy(
        dialect = next,
        host = if (next == DatabaseDialect.SQLITE) "localhost" else host,
        username = if (next == DatabaseDialect.SQLITE) "" else username,
        includedSchemas = emptySet(),
        name = if (name.isBlank() || name == dialect.displayName) next.displayName else name,
        port = enteredPort?.takeUnless { it == dialect.defaultPort } ?: next.defaultPort,
        database =
            when {
                next == DatabaseDialect.SQLITE || dialect == DatabaseDialect.SQLITE -> next.defaultDatabase
                next == DatabaseDialect.REDIS -> next.defaultDatabase
                database == dialect.defaultDatabase || database.isBlank() -> next.defaultDatabase
                else -> database
            },
        catalog = catalog.ifBlank { DatabaseConnectionProfile.DEFAULT_STARROCKS_CATALOG },
        readOnly = readOnly || !next.supportsReviewedSql || next == DatabaseDialect.SQLITE,
        sslMode =
            when {
                next == DatabaseDialect.SQLITE -> next.defaultSslMode
                sslMode == dialect.defaultSslMode -> next.defaultSslMode
                sslMode !in next.sslModes -> DatabaseSslMode.VERIFY_FULL
                else -> sslMode
            },
    )

private const val MAX_PORT_DIGITS = 5
private const val MAX_TIMEOUT_DIGITS = 3
