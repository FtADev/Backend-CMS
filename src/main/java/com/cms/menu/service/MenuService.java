package com.cms.menu.service;

import com.cms.common.event.Events;
import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.common.response.FieldError;
import com.cms.locale.service.LocaleService;
import com.cms.menu.dto.CreateMenuRequest;
import com.cms.menu.dto.MenuItemPayload;
import com.cms.menu.dto.MenuResponse;
import com.cms.menu.dto.UpdateMenuRequest;
import com.cms.menu.dto.UpdateMenuTreeRequest;
import com.cms.menu.repository.MenuRepository;
import com.cms.menu.repository.MenuRepository.ItemRow;
import com.cms.menu.repository.MenuRepository.MenuRow;
import com.cms.security.service.Authorities.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.net.URI;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Menu administration and public menu delivery.
 *
 * <p>A submitted tree is fully validated before anything is written: depth (5), item
 * count, duplicate identifiers, label/href bounds and entry references. The whole tree
 * is then replaced in one transaction under the menu row lock, so a partial tree can
 * never commit.
 */
@Service
public class MenuService {

    private static final int MAX_DEPTH = 5;
    private static final int MAX_ITEMS = 500;
    private static final int MAX_LABEL = 120;
    private static final int MAX_HREF = 500;
    private static final Pattern UID = Pattern.compile("^[a-z0-9][a-z0-9-]{0,63}$");

    private final MenuRepository menus;
    private final LocaleService locales;
    private final Events events;

    public MenuService(MenuRepository menus, LocaleService locales, Events events) {
        this.menus = menus;
        this.locales = locales;
        this.events = events;
    }

    @Transactional(readOnly = true)
    public List<MenuResponse> list(String locale) {
        String wanted = StringUtils.hasText(locale) ? locale.trim() : null;
        return menus.findAll(wanted).stream().map(this::toResponse).toList();
    }

    @Transactional(readOnly = true)
    public MenuResponse get(String uid) {
        return toResponse(require(uid));
    }

    @Transactional
    public MenuResponse create(CreateMenuRequest request, CurrentUser actor) {
        String name = requireText(request.name(), "name", MAX_LABEL);
        String locale = requireText(request.locale(), "locale", 16);
        locales.requireEnabledLocale(locale, "locale");
        String uid = resolveUid(request.uid(), name);
        if (menus.existsByUid(uid)) {
            throw new ApiException(ErrorCode.DUPLICATE_KEY, "Menu '" + uid + "' already exists.");
        }
        List<Node> tree = validateTree(request.items());

        MenuRow row = new MenuRow(UUID.randomUUID(), uid, name, trimToNull(request.description()),
                locale, 0, null);
        menus.insert(row);
        insertTree(row.id(), tree);
        events.record("menu.created", "menu", uid, "Menu " + uid + " created");
        return toResponse(require(uid));
    }

    /** Full update: present metadata fields replace their values, {@code items} the tree. */
    @Transactional
    public MenuResponse update(String uid, UpdateMenuRequest request, CurrentUser actor) {
        MenuRow row = lock(uid);
        requireVersion(request.version(), row);
        String name = request.name() == null ? row.name()
                : requireText(request.name(), "name", MAX_LABEL);
        String description = request.description() == null ? row.description()
                : trimToNull(request.description());
        String locale = request.locale() == null ? row.locale()
                : requireText(request.locale(), "locale", 16);
        if (!locale.equals(row.locale())) {
            locales.requireEnabledLocale(locale, "locale");
        }
        List<Node> tree = request.items() == null ? null : validateTree(request.items());

        int updated = menus.updateMetadata(row.id(), name, description, locale, row.version());
        requireSingleUpdate(updated);
        if (tree != null) {
            menus.deleteItems(row.id());
            insertTree(row.id(), tree);
        }
        events.record("menu.updated", "menu", uid, "Menu " + uid + " updated");
        return toResponse(require(uid));
    }

    /** Tree-only update: menu metadata is deliberately untouched. */
    @Transactional
    public MenuResponse updateItems(String uid, UpdateMenuTreeRequest request, CurrentUser actor) {
        MenuRow row = lock(uid);
        requireVersion(request.version(), row);
        List<Node> tree = validateTree(request.items());
        menus.deleteItems(row.id());
        insertTree(row.id(), tree);
        requireSingleUpdate(menus.touch(row.id(), row.version()));
        events.record("menu.updated", "menu", uid, "Menu " + uid + " items updated");
        return toResponse(require(uid));
    }

    @Transactional
    public void delete(String uid, CurrentUser actor) {
        MenuRow row = lock(uid);
        menus.delete(row.id());
        events.record("menu.deleted", "menu", uid, "Menu " + uid + " deleted");
    }

    /**
     * Anonymous delivery. A requested locale must resolve to the menu's locale through
     * the public fallback chain, so a disabled or unrelated locale is a 404.
     */
    @Transactional(readOnly = true)
    public PublicView publicMenu(String uid, String requestedLocale) {
        MenuRow row = menus.findByUid(uid)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND, "The menu was not found."));
        List<String> chain = locales.publicFallbackChain(requestedLocale);
        if (!chain.contains(row.locale())) {
            throw new ApiException(ErrorCode.NOT_FOUND, "The menu was not found.");
        }
        List<MenuItemPayload> items = publicItems(row.id());
        return new PublicView(new MenuResponse(row.id().toString(), row.uid(), row.name(),
                row.description(), row.locale(), items, row.updatedAt(), row.version()),
                row.version());
    }

    private List<MenuItemPayload> publicItems(UUID menuId) {
        Map<UUID, List<ItemRow>> byParent = new HashMap<>();
        Set<UUID> referencedEntries = new HashSet<>();
        for (ItemRow item : menus.items(menuId)) {
            byParent.computeIfAbsent(item.parentId(), key -> new ArrayList<>()).add(item);
            if (item.entryId() != null) {
                referencedEntries.add(item.entryId());
            }
        }
        Set<UUID> published = menus.publishedEntryIds(referencedEntries);
        return assemble(byParent, null, published);
    }

    private MenuResponse toResponse(MenuRow row) {
        Map<UUID, List<ItemRow>> byParent = new HashMap<>();
        for (ItemRow item : menus.items(row.id())) {
            byParent.computeIfAbsent(item.parentId(), key -> new ArrayList<>()).add(item);
        }
        return new MenuResponse(row.id().toString(), row.uid(), row.name(), row.description(),
                row.locale(), assemble(byParent, null, null), row.updatedAt(), row.version());
    }

    /**
     * @param publishedEntryIds {@code null} for admin views (no filtering), otherwise the
     *                           pre-fetched set of published entry ids to retain
     */
    private List<MenuItemPayload> assemble(Map<UUID, List<ItemRow>> byParent, UUID parentId,
                                           Set<UUID> publishedEntryIds) {
        List<MenuItemPayload> result = new ArrayList<>();
        for (ItemRow item : byParent.getOrDefault(parentId, List.of())) {
            if (publishedEntryIds != null && item.entryId() != null
                    && !publishedEntryIds.contains(item.entryId())) {
                continue;
            }
            result.add(new MenuItemPayload(item.id().toString(), item.label(), item.href(),
                    item.entryId() == null ? null : item.entryId().toString(),
                    assemble(byParent, item.id(), publishedEntryIds)));
        }
        return result;
    }

    /** Normalizes and validates a submitted tree, returning server-side identifiers. */
    private List<Node> validateTree(List<MenuItemPayload> payload) {
        if (payload == null) {
            throw validation("items", "REQUIRED", "items is required.");
        }
        Set<String> suppliedIds = new HashSet<>();
        int[] count = {0};
        List<Node> tree = validateLevel(payload, 1, suppliedIds, count);
        if (count[0] > MAX_ITEMS) {
            throw validation("items", "TOO_MANY_ITEMS",
                    "A menu may contain at most " + MAX_ITEMS + " items.");
        }
        return tree;
    }

    private List<Node> validateLevel(List<MenuItemPayload> payload, int depth, Set<String> ids,
                                     int[] count) {
        if (depth > MAX_DEPTH) {
            throw validation("items", "DEPTH_EXCEEDED",
                    "A menu tree may be at most " + MAX_DEPTH + " levels deep.");
        }
        List<Node> nodes = new ArrayList<>();
        int position = 0;
        for (MenuItemPayload item : payload) {
            if (item == null) {
                throw validation("items", "NULL_ITEM", "Menu items must not be null.");
            }
            count[0]++;
            if (count[0] > MAX_ITEMS) {
                throw validation("items", "TOO_MANY_ITEMS",
                        "A menu may contain at most " + MAX_ITEMS + " items.");
            }
            String rawId = trimToNull(item.id());
            if (rawId != null && !ids.add(rawId)) {
                throw validation("items", "DUPLICATE_ITEM_ID",
                        "Menu item id '" + rawId + "' appears more than once.");
            }
            UUID id = parseUuid(rawId).orElse(UUID.randomUUID());
            String label = requireText(item.label(), "items.label", MAX_LABEL);
            String href = validateHref(item.href());
            UUID entryId = parseUuid(trimToNull(item.entryId())).orElse(null);
            if (trimToNull(item.entryId()) != null && entryId == null) {
                throw validation("items.entryId", "INVALID_ENTRY",
                        "entryId must be an entry UUID.");
            }
            if (entryId != null && !menus.entryExists(entryId)) {
                throw validation("items.entryId", "UNKNOWN_ENTRY",
                        "The referenced entry does not exist.");
            }
            List<Node> children = item.children() == null ? List.of()
                    : validateLevel(item.children(), depth + 1, ids, count);
            nodes.add(new Node(id, label, href, entryId, position++, children));
        }
        return nodes;
    }

    private void insertTree(UUID menuId, List<Node> nodes) {
        for (Node node : nodes) {
            menus.insertItem(node.id(), menuId, null, node.label(), node.href(),
                    node.entryId(), node.position());
        }
        for (Node node : nodes) {
            insertChildren(menuId, node);
        }
    }

    private void insertChildren(UUID menuId, Node parent) {
        for (Node child : parent.children()) {
            menus.insertItem(child.id(), menuId, parent.id(), child.label(), child.href(),
                    child.entryId(), child.position());
        }
        for (Node child : parent.children()) {
            insertChildren(menuId, child);
        }
    }

    private String validateHref(String value) {
        String href = trimToNull(value);
        if (href == null) {
            return null;
        }
        if (href.length() > MAX_HREF) {
            throw validation("items.href", "MAX_LENGTH",
                    "href may contain at most " + MAX_HREF + " characters.");
        }
        String lower = href.toLowerCase(Locale.ROOT);
        if (lower.startsWith("javascript:") || lower.startsWith("data:")
                || lower.startsWith("vbscript:")) {
            throw validation("items.href", "UNSAFE_HREF",
                    "href must be a relative path, an anchor or an http(s) URL.");
        }
        if (href.startsWith("/") || href.startsWith("#") || href.startsWith("?")) {
            return href;
        }
        try {
            URI uri = URI.create(href);
            if (uri.getScheme() == null
                    || (!"http".equalsIgnoreCase(uri.getScheme())
                    && !"https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null) {
                throw validation("items.href", "UNSAFE_HREF",
                        "href must be a relative path, an anchor or an http(s) URL.");
            }
        } catch (IllegalArgumentException ex) {
            throw validation("items.href", "UNSAFE_HREF",
                    "href must be a relative path, an anchor or an http(s) URL.");
        }
        return href;
    }

    private String resolveUid(String requested, String name) {
        String candidate = trimToNull(requested);
        if (candidate == null) {
            candidate = name.toLowerCase(Locale.ROOT)
                    .replaceAll("[^a-z0-9]+", "-")
                    .replaceAll("(^-+|-+$)", "");
            if (candidate.length() > 64) {
                candidate = candidate.substring(0, 64).replaceAll("-+$", "");
            }
            if (candidate.isBlank()) {
                candidate = "menu-" + UUID.randomUUID().toString().substring(0, 8);
            }
        }
        if (!UID.matcher(candidate).matches()) {
            throw validation("uid", "INVALID_UID",
                    "uid must be 1-64 lowercase letters, digits or hyphens.");
        }
        return candidate;
    }

    private MenuRow require(String uid) {
        return menus.findByUid(uid)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND,
                        "The menu was not found."));
    }

    private MenuRow lock(String uid) {
        return menus.findForUpdate(uid)
                .orElseThrow(() -> new ApiException(ErrorCode.NOT_FOUND,
                        "The menu was not found."));
    }

    private void requireVersion(Long requested, MenuRow row) {
        if (requested != null && requested != row.version()) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION,
                    "The menu was modified by someone else. Reload and retry.");
        }
    }

    private void requireSingleUpdate(int rows) {
        if (rows != 1) {
            throw new ApiException(ErrorCode.CONCURRENT_MODIFICATION,
                    "The menu was modified by someone else. Reload and retry.");
        }
    }

    private String requireText(String value, String field, int max) {
        String text = trimToNull(value);
        if (text == null) {
            throw validation(field, "REQUIRED", field + " is required.");
        }
        if (text.length() > max) {
            throw validation(field, "MAX_LENGTH",
                    field + " may contain at most " + max + " characters.");
        }
        return text;
    }

    private static Optional<UUID> parseUuid(String value) {
        if (value == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(UUID.fromString(value));
        } catch (IllegalArgumentException ex) {
            return Optional.empty();
        }
    }

    private static String trimToNull(String value) {
        return StringUtils.hasText(value) ? value.trim() : null;
    }

    private ApiException validation(String field, String code, String message) {
        return new ApiException(ErrorCode.VALIDATION_FAILED, message,
                List.of(new FieldError(field, code, message)));
    }

    private record Node(UUID id, String label, String href, UUID entryId, int position,
                        List<Node> children) {
    }

    /** Public payload with the version used for its ETag. */
    public record PublicView(MenuResponse body, long version) {
    }
}
