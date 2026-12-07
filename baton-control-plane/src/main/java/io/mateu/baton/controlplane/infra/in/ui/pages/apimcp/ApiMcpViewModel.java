package io.mateu.baton.controlplane.infra.in.ui.pages.apimcp;

import io.mateu.baton.controlplane.infra.in.ui.commons.crud.CatalogueEditor;
import io.mateu.baton.controlplane.application.out.query.ApiMcpQueryService;
import io.mateu.baton.controlplane.application.out.query.dto.ApiMcpDto;
import io.mateu.baton.controlplane.application.usecases.apimcp.create.CreateApiMcpCommand;
import io.mateu.baton.controlplane.application.usecases.apimcp.create.CreateApiMcpUseCase;
import io.mateu.baton.controlplane.application.usecases.apimcp.exposetools.ExposeApiToolsCommand;
import io.mateu.baton.controlplane.application.usecases.apimcp.exposetools.ExposeApiToolsUseCase;
import io.mateu.baton.controlplane.application.usecases.apimcp.importoperations.ImportApiOperationsUseCase;
import io.mateu.baton.controlplane.application.usecases.apimcp.replacecredential.ReplaceApiMcpCredentialCommand;
import io.mateu.baton.controlplane.application.usecases.apimcp.replacecredential.ReplaceApiMcpCredentialUseCase;
import io.mateu.baton.controlplane.application.usecases.apimcp.update.UpdateApiMcpCommand;
import io.mateu.baton.controlplane.application.usecases.apimcp.update.UpdateApiMcpUseCase;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiKind;
import io.mateu.uidl.annotations.Action;
import io.mateu.uidl.annotations.Toolbar;
import io.mateu.uidl.annotations.Colspan;
import io.mateu.uidl.annotations.Help;
import io.mateu.uidl.annotations.HiddenInCreate;
import io.mateu.uidl.annotations.HiddenInList;
import io.mateu.uidl.annotations.MasterDetail;
import io.mateu.uidl.annotations.Multiline;
import io.mateu.uidl.annotations.ReadOnly;
import io.mateu.uidl.annotations.Section;
import io.mateu.uidl.annotations.Stereotype;
import io.mateu.uidl.data.FieldStereotype;
import io.mateu.uidl.data.State;
import io.mateu.uidl.data.Message;
import io.mateu.uidl.interfaces.HttpRequest;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Scope;
import org.springframework.stereotype.Service;

import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiAuth;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiAuthType;
import io.mateu.baton.controlplane.domain.aggregates.apimcp.vo.ApiKeyLocation;
import io.mateu.uidl.annotations.FileUpload;
import io.mateu.uidl.annotations.Hidden;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Turning an API this deployment already talks to into tools an agent can be given.
 *
 * <p><b>Import</b> reads the API's document and stores the operations not yet listed, unticked.
 * <b>Save</b> stores the entry and which operations are offered, and the secret only when a new one
 * was typed: an empty field never clears it. The secret is never shown back.
 */
@Service
@Scope("prototype")
@RequiredArgsConstructor
public class ApiMcpViewModel implements CatalogueEditor<ApiMcpDto> {

    @Section("API")
    @ReadOnly
    @HiddenInCreate
    String id;

    @HiddenInList
    @Help("Referenced by agents. Cannot be changed once created.")
    String newId;

    @NotEmpty
    String name;

    @NotNull
    @Help("REST is described by an OpenAPI document (JSON or YAML), SOAP by a WSDL.")
    ApiKind kind;

    @Help("Where calls go — e.g. https://api.example.com/v1. Leave empty to use the first server "
            + "the OpenAPI document declares, or the WSDL's service address.")
    String baseUrl;

    @Multiline
    @HiddenInList
    @Help("For whoever reads this catalogue. What a MODEL reads is each tool's own description, "
            + "below.")
    String description;

    @Section("Description document")
    @HiddenInList
    @Help("Where the OpenAPI document or WSDL is fetched from. Leave empty when you paste or "
            + "upload it below.")
    String specUrl;

    @HiddenInList
    @FileUpload(accept = ".json,.yaml,.yml,.wsdl,.xml", maxBytes = 5_000_000,
            storage = FileUpload.INLINE)
    @Help("Upload the OpenAPI document or WSDL instead of giving a URL. It replaces the pasted "
            + "document when you save or import.")
    String specFile;

    @Multiline
    @HiddenInList
    @Colspan(2)
    @Help("Or paste the document here. When there is a document here it is used, and the URL "
            + "above is only the base for relative imports in a WSDL.")
    String specContent;


    @Section("Authentication")
    @HiddenInList
    @Help("How Baton authenticates to the API. 'From spec' places the secret where the OpenAPI "
            + "document's security scheme says (a bearer token if it says nothing). 'Forward caller' "
            + "passes on the token of whoever called the MCP tool. 'WS-Security' is a SOAP "
            + "UsernameToken.")
    ApiAuthType authType = ApiAuthType.FROM_SPEC;

    @HiddenInList
    @Hidden("state.authType != 'BASIC' && state.authType != 'WS_SECURITY'")
    @Help("The password is the secret below")
    String username;

    @HiddenInList
    @Hidden("state.authType != 'API_KEY'")
    @Help("The header, query parameter or cookie that carries the key, e.g. X-API-Key")
    String keyName;

    @HiddenInList
    @Hidden("state.authType != 'API_KEY'")
    ApiKeyLocation keyIn = ApiKeyLocation.HEADER;

    @HiddenInList
    @Hidden("state.authType != 'OAUTH2_CLIENT_CREDENTIALS' && state.authType != 'TOKEN_EXCHANGE'")
    @Help("The token endpoint, e.g. https://idp.example.com/realms/x/protocol/openid-connect/token")
    String tokenUrl;

    @HiddenInList
    @Hidden("state.authType != 'OAUTH2_CLIENT_CREDENTIALS' && state.authType != 'TOKEN_EXCHANGE'")
    @Help("The client secret is the secret below")
    String clientId;

    @HiddenInList
    @Hidden("state.authType != 'OAUTH2_CLIENT_CREDENTIALS' && state.authType != 'TOKEN_EXCHANGE'")
    @Help("Space-separated, optional")
    String scope;

    @HiddenInList
    @Hidden("state.authType != 'TOKEN_EXCHANGE'")
    @Help("Who the exchanged token is for: in Keycloak, the API's client id. The caller's token is "
            + "traded for one only this API accepts; the client secret is the secret below")
    String audience;

    @ReadOnly
    @Help("Whether a secret is stored: the token, API key, password or client secret. It is "
            + "never shown, here or anywhere else.")
    String credentialStatus;

    @HiddenInList
    @Stereotype(FieldStereotype.password)
    @Help("Leave empty to keep the stored secret. A new one typed here is stored when you save.")
    String newSecret;

    @Section("Tools")
    @HiddenInList
    @ReadOnly
    @Help("Result of the last 'Import operations' in this session. Not stored.")
    String lastImport;

    @HiddenInList
    @Colspan(2)
    @MasterDetail(minHeightWhenDetailVisible = "22rem;")
    @Help("The API's operations. Import adds the new ones unticked; only the ticked ones are "
            + "offered as tools.")
    List<ExposedToolViewModel> tools;

    @Section("Status")
    boolean enabled;

    final CreateApiMcpUseCase createApiMcpUseCase;
    final UpdateApiMcpUseCase updateApiMcpUseCase;
    final ReplaceApiMcpCredentialUseCase replaceApiMcpCredentialUseCase;
    final ImportApiOperationsUseCase importApiOperationsUseCase;
    final ExposeApiToolsUseCase exposeApiToolsUseCase;
    final ApiMcpQueryService apiMcpQueryService;

    public String create(HttpRequest httpRequest) {
        return createApiMcpUseCase.handle(
                new CreateApiMcpCommand(newId, name, kind, baseUrl, specUrl, specContent(),
                        auth(), description));
    }

    /**
     * Saves the entry and the offer together, because to the person on this screen they are one
     * edit. They are two use cases underneath, since the offer has invariants of its own.
     */
    public void save(HttpRequest httpRequest) {
        updateApiMcpUseCase.handle(new UpdateApiMcpCommand(id, name, kind, baseUrl, specUrl,
                specContent(), auth(), description, enabled));
        if (newSecret != null && !newSecret.isBlank()) {
            // Typed on purpose; an empty field keeps the stored secret.
            replaceApiMcpCredentialUseCase.handle(new ReplaceApiMcpCredentialCommand(id, newSecret));
            newSecret = null;
            credentialStatus = "set";
        }
        exposeApiToolsUseCase.handle(new ExposeApiToolsCommand(id,
                (tools == null ? List.<ExposedToolViewModel>of() : tools).stream()
                        .map(t -> new ExposeApiToolsCommand.Tool(t.operation(), t.toolName(),
                                t.description(), roles(t.requiredRoles()), t.exposed()))
                        .toList()));
    }

    /**
     * Asks the API what it can do, and adds what is not already listed — unticked, so nothing
     * becomes a tool until somebody decides it should.
     *
     * <p>The new operations are stored at once, unticked. Adds rather than replaces. Re-importing after a spec changes is the normal case, and the
     * descriptions in this table were written by a person — wiping them because the spec grew an
     * endpoint would be losing the only part of this that cannot be regenerated.
     */
    @Toolbar
    @Action(idempotent = true)
    public Object importOperations(HttpRequest httpRequest) {
        if (id == null || id.isBlank()) {
            throw new IllegalStateException("Save this API before importing its operations");
        }
        // What is in the form, not what is saved: a newly pasted or uploaded version is the one
        // the operator wants to pick from.
        List<io.mateu.baton.controlplane.application.out.apispec.ApiOperation> operations;
        try {
            operations = importApiOperationsUseCase.handle(kind, blankToNull(specUrl), specContent());
        } catch (IllegalArgumentException e) {
            // About the operator's document, and worded for them.
            return Message.error(e.getMessage());
        }
        var current = tools == null ? new ArrayList<ExposedToolViewModel>() : new ArrayList<>(tools);
        var known = current.stream().map(ExposedToolViewModel::operation).toList();
        var stored = apiMcpQueryService.getById(id).map(ApiMcpDto::tools).orElse(List.of());
        var storedOperations = stored.stream().map(ApiMcpDto.ExposedToolDto::operation).toList();
        var toStore = new ArrayList<ExposeApiToolsCommand.Tool>(stored.stream()
                .map(t -> new ExposeApiToolsCommand.Tool(t.operation(), t.toolName(), t.description(),
                        t.requiredRoles(), t.exposed()))
                .toList());
        var names = new java.util.HashSet<String>(toStore.stream().map(ExposeApiToolsCommand.Tool::toolName).toList());
        current.forEach(t -> names.add(t.toolName()));
        var added = 0;
        for (var operation : operations) {
            var name = suggestedName(operation.operationId(), operation.reference());
            if (!storedOperations.contains(operation.reference()) && !known.contains(operation.reference())) {
                // Two operations may suggest the same name (an operationId reused across ports).
                var base = name;
                for (int n = 2; names.contains(name); n++) {
                    name = base + "_" + n;
                }
                names.add(name);
            }
            if (!storedOperations.contains(operation.reference())) {
                toStore.add(new ExposeApiToolsCommand.Tool(operation.reference(), name,
                        operation.summary(), List.of(), false));
            }
            if (known.contains(operation.reference())) {
                continue;
            }
            current.add(new ExposedToolViewModel(operation.reference(), name,
                    // The spec's summary is offered as a starting point and never as the
                    // description: it is written for someone reading the spec, not for a model
                    // deciding whether to call the thing. Left blank when there is none, because a
                    // blank field is a prompt and a bad description is not.
                    operation.summary(),
                    null,
                    false));
            added++;
        }
        // Stored straight away: they arrive unticked, so nothing is offered until someone ticks
        // them and saves, and the list survives leaving the screen.
        try {
            exposeApiToolsUseCase.handle(new ExposeApiToolsCommand(id, toStore));
        } catch (IllegalArgumentException e) {
            return Message.error(e.getMessage());
        }
        tools = current;
        lastImport = operations.size() + " operation(s) declared, " + added
                + " new (unticked: tick the ones to offer as tools, then save)";
        return List.of(new Message(lastImport), new State(this));
    }

    @Toolbar
    @Action(confirmationRequired = true,
            confirmationTitle = "Replace this API's credential?",
            confirmationMessage = "The stored secret is overwritten and cannot be recovered.")
    public Object replaceCredential(HttpRequest httpRequest) {
        if (newSecret == null || newSecret.isBlank()) {
            // The button is in the header of the view as well as the editor, where this field is
            // always empty. Clearing on an empty field made one misclick there erase the key; a
            // API that should not be used is disabled instead.
            return Message.error("Type the new secret in 'New secret' first (Edit). To stop using "
                    + "this API, disable it.");
        }
        replaceApiMcpCredentialUseCase.handle(new ReplaceApiMcpCredentialCommand(id, newSecret));
        newSecret = null;
        credentialStatus = "set";
        return List.of(new Message("Credential replaced"), new State(this));
    }

    @Override
    public String id() {
        return id;
    }

    public ApiMcpViewModel load(ApiMcpDto dto) {
        id = dto.id();
        newId = dto.id();
        name = dto.name();
        kind = dto.kind();
        baseUrl = dto.baseUrl();
        specUrl = dto.specUrl();
        specContent = dto.specContent();
        specFile = null;
        var auth = dto.auth();
        authType = auth.type();
        username = auth.username();
        keyName = auth.keyName();
        keyIn = auth.keyIn() == null ? ApiKeyLocation.HEADER : auth.keyIn();
        tokenUrl = auth.tokenUrl();
        clientId = auth.clientId();
        scope = auth.scope();
        audience = auth.audience();
        description = dto.description();
        credentialStatus = dto.credentialSet() ? "set" : "missing";
        newSecret = null;
        lastImport = null;
        tools = dto.tools().stream()
                .map(t -> new ExposedToolViewModel(t.operation(), t.toolName(), t.description(),
                        String.join(", ", t.requiredRoles()), t.exposed()))
                .toList();
        enabled = dto.enabled();
        return this;
    }

    /**
     * The document as it stands in the form. An uploaded file arrives as a data URI and wins over
     * the text area, which then shows it, so what is saved is what the operator can see.
     */
    private String specContent() {
        if (specFile != null && !specFile.isBlank()) {
            specContent = decodeUpload(specFile);
            specFile = null;
        }
        return blankToNull(specContent);
    }

    static String decodeUpload(String dataUri) {
        var comma = dataUri.indexOf(',');
        if (!dataUri.startsWith("data:") || comma < 0) {
            // Not a data URI: whatever the browser sent is the content itself.
            return dataUri;
        }
        var header = dataUri.substring(0, comma);
        var payload = dataUri.substring(comma + 1);
        if (header.endsWith(";base64")) {
            return new String(Base64.getMimeDecoder().decode(payload), StandardCharsets.UTF_8);
        }
        return URLDecoder.decode(payload, StandardCharsets.UTF_8);
    }

    private ApiAuth auth() {
        return new ApiAuth(authType, username, keyName, keyIn, tokenUrl, clientId, scope, audience);
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static List<String> roles(String csv) {
        return csv == null || csv.isBlank() ? List.of()
                : Arrays.stream(csv.split(",")).map(String::trim).filter(r -> !r.isEmpty()).toList();
    }

    /** A name to start from. The operator is expected to improve it; the spec rarely names well. */
    private static String suggestedName(String operationId, String reference) {
        return operationId != null && !operationId.isBlank()
                ? operationId
                : reference.toLowerCase().replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
    }

    @Override
    public String toString() {
        return id != null ? name : "New API MCP server";
    }
}
