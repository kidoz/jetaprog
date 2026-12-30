package su.kidoz.jetaprog.app.ui.database

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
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
import su.kidoz.jetaprog.app.database.connectionAdvice
import su.kidoz.jetaprog.app.database.grantTarget
import su.kidoz.jetaprog.app.database.importAddress
import su.kidoz.jetaprog.app.database.sameLogin
import su.kidoz.jetaprog.app.ui.components.ButtonStyle
import su.kidoz.jetaprog.app.ui.components.HorizontalSplitter
import su.kidoz.jetaprog.app.ui.components.IntelliJButton
import su.kidoz.jetaprog.app.ui.components.IntelliJCheckbox
import su.kidoz.jetaprog.app.ui.components.IntelliJDropdown
import su.kidoz.jetaprog.app.ui.components.IntelliJTextField
import su.kidoz.jetaprog.app.ui.components.ToolWindowButton
import su.kidoz.jetaprog.app.ui.components.VerticalSplitter
import su.kidoz.jetaprog.app.ui.dialogs.ConfirmationDialog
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
    manager: DatabaseState? = null,
    onChoose: (DatabaseConnectionProfile?) -> Unit = {},
) {
    val colors = LocalIntelliJColors.current
    var pending by remember(initialProfile.id) { mutableStateOf<(() -> Unit)?>(null) }
    var section by remember(initialProfile.id) { mutableStateOf("General") }
    var showList by remember { mutableStateOf(false) }
    var findEngine by remember(initialProfile.id) { mutableStateOf(false) }
    var address by remember(initialProfile.id) { mutableStateOf("") }
    var addressError by remember(initialProfile.id) { mutableStateOf(false) }
    var rememberPassword by remember(initialProfile.id) { mutableStateOf(true) }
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
            group = profile.group.trim(),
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

    val reusePassword = !isNew && hasStoredCredential && initialProfile.sameLogin(draftProfile)
    val noStoredPassword = clearStoredPassword || (hasStoredCredential && !reusePassword)

    fun changed(): Boolean =
        profile != initialProfile || portText != initialProfile.port.toString() ||
            timeoutText != initialProfile.connectTimeoutSeconds.toString() || password.isNotEmpty() ||
            clearStoredPassword || address.isNotBlank() || !rememberPassword

    fun chooseDialect(dialect: DatabaseDialect) {
        findEngine = false
        if (profile.dialect == dialect) return
        profile = profile.withDialect(dialect, parsedPort)
        password = ""
        showPassword = false
        clearStoredPassword = hasStoredCredential && dialect != initialProfile.dialect
        portText = profile.port.toString()
        onClearTestState()
    }

    fun validate(): Boolean {
        showValidation = true
        val error = fieldErrors.keys.firstOrNull() ?: return true
        section = if (error == DatabaseProfileField.CONNECT_TIMEOUT) "Advanced" else "General"
        findEngine = false
        return false
    }

    fun switchTo(next: DatabaseConnectionProfile?) {
        showList = false
        if (next?.id == initialProfile.id) return
        if (changed()) pending = { onChoose(next) } else onChoose(next)
    }
    pending?.let { action ->
        ConfirmationDialog(
            title = "Discard connection changes?",
            message = "The current draft has unsaved changes.",
            confirmLabel = "Discard",
            onConfirm = {
                pending = null
                action()
            },
            onDismiss = { pending = null },
        )
    }

    @Composable
    fun GeneralFields() {
        if (findEngine) {
            EngineSearch(::chooseDialect)
        } else {
            Row(
                horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
                IntelliJDropdown(
                    label = "Database engine",
                    selectedItem = profile.dialect,
                    items = DatabaseDialect.entries,
                    itemToString = { it.displayName },
                    onItemSelected = ::chooseDialect,
                    modifier = Modifier.weight(1f),
                )
                ToolWindowButton(
                    Icons.Default.Search,
                    { findEngine = true },
                    "Find database engine",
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
                            if (input.length <= MAX_PORT_DIGITS &&
                                input.all(Char::isDigit)
                            ) {
                                portText = input
                                markEdited(DatabaseProfileField.PORT)
                            }
                        },
                        label =
                            if (profile.dialect ==
                                DatabaseDialect.STARROCKS
                            ) {
                                "FE Port"
                            } else {
                                "Port"
                            },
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
                                reusePassword && !clearStoredPassword -> "Saved for session"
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
                        text =
                            when {
                                hasStoredCredential && !reusePassword -> "Login changed. Check the password."
                                !rememberPassword -> "The password is used only for testing."
                                else -> "Console passwords stay in memory for this session."
                            },
                        color = LocalIntelliJColors.current.textSecondary,
                        fontSize = 11.sp,
                        modifier = Modifier.weight(1f),
                    )
                    if (reusePassword && password.isEmpty()) {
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

                if (password.isNotEmpty() || (reusePassword && !clearStoredPassword)) {
                    IntelliJCheckbox(
                        checked = rememberPassword,
                        onCheckedChange = { rememberPassword = it },
                        label = "Keep password for this session",
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp)) {
                EnvironmentPicker(profile, {
                    profile = it
                    onClearTestState()
                }, Modifier.weight(1f))
                IntelliJTextField(
                    profile.group,
                    {
                        profile = profile.copy(group = it)
                        onClearTestState()
                    },
                    Modifier.weight(1f),
                    label = "Group",
                    placeholder = "Optional folder",
                )
            }
            if (profile.production) {
                Text(
                    "Production · review every console run",
                    color = colors.error,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.lg.dp)) {
                IntelliJCheckbox(
                    checked = profile.readOnly,
                    onCheckedChange = {
                        profile = profile.copy(readOnly = it)
                        onClearTestState()
                    },
                    label = if (profile.dialect.isSql) "Request read-only access from driver" else "Read-only session",
                )

                IntelliJCheckbox(
                    checked = profile.favorite,
                    onCheckedChange = {
                        profile = profile.copy(favorite = it)
                        onClearTestState()
                    },
                    label = "Favorite",
                )
            }
        }
    }

    @Composable
    fun SecurityFields() {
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
        }

        Text(
            if (profile.sslMode ==
                DatabaseSslMode.VERIFY_FULL
            ) {
                "Verify Full checks the certificate and server name."
            } else {
                "Without Verify Full, sending a remote password requires approval each time."
            },
            color = colors.textSecondary,
        )
        HorizontalSplitter()
        DatabaseTunnel(parsedPort ?: profile.port) { local ->
            profile = profile.copy(host = "127.0.0.1", port = local)
            portText = local.toString()
            password = ""
            clearStoredPassword = hasStoredCredential
            section = "General"
            onClearTestState()
        }
    }

    @Composable
    fun DiscoveryFields() {
        if (profile.dialect != DatabaseDialect.SQLITE) {
            Text(
                "Discovery",
                color = LocalIntelliJColors.current.textPrimary,
                fontWeight = FontWeight.Medium,
            )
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
                val objects =
                    if (profile.dialect ==
                        DatabaseDialect.REDIS
                    ) {
                        "keys"
                    } else {
                        "collections"
                    }
                Text(
                    "Load up to 500 $objects on demand.",
                    color = LocalIntelliJColors.current.textSecondary,
                )
            }
        }

        Text(
            "Loading metadata is on demand. Changing scope takes effect after saving and loading objects.",
            color = colors.textSecondary,
        )
    }

    @Composable
    fun AdvancedFields() {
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

        Text(
            "Connection timeout in seconds. This does not change statement execution limits.",
            color = colors.textSecondary,
        )
        Text("Destination", color = colors.textPrimary)
        val target = draftProfile.copy(port = parsedPort ?: profile.dialect.defaultPort)
        val previewUrl =
            when {
                fieldErrors.keys.any {
                    it != DatabaseProfileField.USERNAME && it != DatabaseProfileField.NAME
                } -> "Check connection settings"

                profile.dialect.isSql -> target.jdbcUrl()

                else -> target.targetSummary()
            }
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
    }

    @Composable
    fun ImportURLFields() {
        Text(
            "Enter a URL without credentials. Applying it replaces the destination and clears the login.",
            color = colors.textSecondary,
        )
        @Suppress("DEPRECATION")
        IntelliJTextField(
            address,
            {
                address = it
                addressError = false
            },
            label = "Connection URL",
            visualTransformation = PasswordVisualTransformation(),
            placeholder = "postgresql://localhost:5432/orders",
            error = if (addressError) "Check the address. Remove credentials and unsupported options." else null,
        )
        IntelliJButton("Apply URL", {
            val imported = profile.importAddress(address)
            address = ""
            addressError = imported == null
            if (imported != null) {
                profile = imported
                portText = imported.port.toString()
                password = ""
                clearStoredPassword = hasStoredCredential
                touchedFields = emptySet()
                showValidation = false
                section = "General"
                onClearTestState()
            }
        }, enabled = address.isNotBlank())
    }

    val hasList = manager != null && manager.profiles.isNotEmpty()
    IntelliJDialog(
        onDismissRequest = onDismiss,
        minWidth = Dimensions.dialogMinWidth.dp,
        maxWidth = if (hasList) Dimensions.dialogSettingsWidth.dp else Dimensions.databaseConnectionDialogMaxWidth.dp,
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth().height(Dimensions.dialogSettingsHeight.dp)) {
            val compact = maxWidth / LocalDensity.current.fontScale < Dimensions.databaseConsoleBarCompactWidth.dp
            Row(Modifier.fillMaxSize()) {
                if (hasList && (!compact || showList)) {
                    SavedConnections(checkNotNull(manager), initialProfile.id, !testing) { switchTo(it) }
                    VerticalSplitter()
                }
                if (compact && showList) {
                    IntelliJButton("Back", { showList = false }, modifier = Modifier.padding(Spacing.sm.dp))
                    return@Row
                }
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(Spacing.lg.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                    ) {
                        DialectBadge(profile.dialect)
                        Text(
                            text = if (isNew) "New database connection" else "Edit database connection",
                            color = LocalIntelliJColors.current.textPrimary,
                            modifier = Modifier.weight(1f),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Medium,
                        )

                        if (profile.production) Text("PROD", color = colors.error)
                        if (compact && hasList) {
                            IntelliJButton("Saved", { showList = true })
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs.dp)) {
                        val tabs =
                            buildList {
                                add("General")
                                if (profile.dialect != DatabaseDialect.SQLITE) {
                                    add("Security")
                                    add("Discovery")
                                }
                                add("Advanced")
                                add("Import URL")
                            }
                        for (tab in tabs) {
                            SnapshotTab(tab, section == tab) {
                                section = tab
                                findEngine = false
                                showPassword = false
                            }
                        }
                    }
                    HorizontalSplitter()
                    key(initialProfile.id, section, findEngine) {
                        Column(
                            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                            verticalArrangement = Arrangement.spacedBy(Spacing.sm.dp),
                        ) {
                            when (section) {
                                "General" -> GeneralFields()
                                "Security" -> SecurityFields()
                                "Discovery" -> DiscoveryFields()
                                "Advanced" -> AdvancedFields()
                                "Import URL" -> ImportURLFields()
                            }
                        }
                    }
                    if (manager != null && (profile.id in manager.mcpAccess || profile.id in manager.mcpStartup) &&
                        (
                            initialProfile.grantTarget() != draftProfile.grantTarget() ||
                                effectiveCredential != null || noStoredPassword || !rememberPassword
                        )
                    ) {
                        Text("Saving revokes MCP sharing for this connection.", color = colors.warning)
                    }
                    if (showValidation &&
                        fieldErrors.isNotEmpty()
                    ) {
                        Text(fieldErrors.values.first(), color = colors.error)
                    }
                    if (testState == ConnectionTestState.Idle) {
                        Text(
                            "${profile.dialect.displayName} · " +
                                "${if (fieldErrors.isEmpty()) draftProfile.targetSummary() else "Check connection fields"} · ${profile.accessLabel()}",
                            color = colors.textSecondary,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            fontSize = 11.sp,
                        )
                    } else {
                        Column(
                            Modifier
                                .heightIn(
                                    max = Dimensions.databaseConnectionListHeight.dp,
                                ).verticalScroll(rememberScrollState()),
                        ) {
                            ConnectionTestBanner(testState)
                        }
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
                                if (validate()) {
                                    onTestConnection(draftProfile, effectiveCredential, noStoredPassword)
                                }
                            },
                            enabled = !testing && section != "Import URL" && !findEngine,
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        IntelliJButton(text = "Cancel", onClick = onDismiss)
                        IntelliJButton(
                            text = "Save",
                            onClick = {
                                if (validate()) {
                                    onSave(
                                        draftProfile,
                                        effectiveCredential.takeIf { rememberPassword },
                                        noStoredPassword || !rememberPassword,
                                    )
                                }
                            },
                            style = ButtonStyle.PRIMARY,
                            enabled = !testing && section != "Import URL" && !findEngine,
                        )
                    }
                }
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
                        "Test passed · " + testState.elapsedMillis?.let { "$it ms · " }.orEmpty() +
                            "${testState.target} · " +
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
                    text = connectionAdvice(testState.message) + "\n" + testState.message,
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
