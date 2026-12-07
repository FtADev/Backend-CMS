package com.cms.integration;

import com.cms.support.AbstractPhase8IT;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MvcResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class MenuIT extends AbstractPhase8IT {

    private static final String BASE = "/api/v1/admin/menus";

    @Test
    void createsAndRoundTripsANestedTree() throws Exception {
        Session session = superAdmin();
        Map<String, Object> body = Map.of(
                "name", "Main navigation",
                "description", "Primary site menu",
                "locale", "en",
                "items", List.of(
                        Map.of("id", "home", "label", "Home", "href", "/"),
                        Map.of("id", "about", "label", "About", "href", "/about",
                                "children", List.of(Map.of("id", "team", "label", "Team",
                                        "href", "/about/team")))));

        MvcResult created = mockMvc.perform(as(post(BASE), session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.data.uid").value("main-navigation"))
                .andExpect(jsonPath("$.data.locale").value("en"))
                .andExpect(jsonPath("$.data.items[0].label").value("Home"))
                .andExpect(jsonPath("$.data.items[1].children[0].label").value("Team"))
                .andReturn();
        String uid = objectMapper.readTree(created.getResponse().getContentAsString())
                .at("/data/uid").asText();

        mockMvc.perform(as(get(BASE + "/" + uid), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2))
                .andExpect(jsonPath("$.data.items[1].children.length()").value(1));
        mockMvc.perform(as(get(BASE).param("locale", "en"), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].uid", org.hamcrest.Matchers.hasItem(uid)));
        mockMvc.perform(as(get(BASE).param("locale", "fa-IR"), session))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(0));

        mockMvc.perform(as(delete(BASE + "/" + uid), session))
                .andExpect(status().isNoContent());
        mockMvc.perform(as(get(BASE + "/" + uid), session))
                .andExpect(status().isNotFound());
    }

    @Test
    void acceptsDepthFiveAndRejectsDepthSix() throws Exception {
        Session session = superAdmin();

        mockMvc.perform(as(post(BASE), session).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "uid", "depth-five", "name", "Depth five", "locale", "en",
                                "items", nested(5)))))
                .andExpect(status().isCreated());

        mockMvc.perform(as(post(BASE), session).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "uid", "depth-six", "name", "Depth six", "locale", "en",
                                "items", nested(6)))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.error.fields[0].code").value("DEPTH_EXCEEDED"));
    }

    @Test
    void rejectsDuplicateIdsUnsafeHrefsAndUnknownLocales() throws Exception {
        Session session = superAdmin();
        String duplicate = objectMapper.writeValueAsString(Map.of("name", "Dup", "locale", "en",
                "items", List.of(Map.of("id", "same", "label", "A", "href", "/a"),
                        Map.of("id", "same", "label", "B", "href", "/b"))));
        mockMvc.perform(as(post(BASE), session).contentType(MediaType.APPLICATION_JSON)
                        .content(duplicate))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fields[0].code").value("DUPLICATE_ITEM_ID"));

        String unsafe = objectMapper.writeValueAsString(Map.of("name", "Unsafe", "locale", "en",
                "items", List.of(Map.of("label", "Click", "href", "javascript:alert(1)"))));
        mockMvc.perform(as(post(BASE), session).contentType(MediaType.APPLICATION_JSON)
                        .content(unsafe))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fields[0].code").value("UNSAFE_HREF"));

        mockMvc.perform(as(post(BASE), session).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "name", "Wrong locale", "locale", "zz", "items", List.of()))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fields[0].code").value("UNKNOWN_LOCALE"));
    }

    @Test
    void rejectsAStaleVersionOnUpdate() throws Exception {
        Session session = superAdmin();
        MvcResult created = mockMvc.perform(as(post(BASE), session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("uid", "concurrent",
                                "name", "Concurrent", "locale", "en",
                                "items", List.of(Map.of("label", "Home", "href", "/"))))))
                .andExpect(status().isCreated()).andReturn();
        long version = objectMapper.readTree(created.getResponse().getContentAsString())
                .at("/data/version").asLong();

        String update = objectMapper.writeValueAsString(Map.of("name", "First rename",
                "version", version));
        mockMvc.perform(as(put(BASE + "/concurrent"), session)
                        .contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isOk());

        mockMvc.perform(as(put(BASE + "/concurrent"), session)
                        .contentType(MediaType.APPLICATION_JSON).content(update))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
    }

    @Test
    void treeOnlyUpdateDoesNotChangeMenuMetadata() throws Exception {
        Session session = superAdmin();
        mockMvc.perform(as(post(BASE), session).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("uid", "tree-only",
                                "name", "Original name", "description", "Original description",
                                "locale", "en", "items", List.of()))))
                .andExpect(status().isCreated());

        mockMvc.perform(as(put(BASE + "/tree-only/items"), session)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of(
                                "items", List.of(Map.of("label", "Docs", "href", "/docs"))))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name").value("Original name"))
                .andExpect(jsonPath("$.data.description").value("Original description"))
                .andExpect(jsonPath("$.data.items[0].label").value("Docs"));
    }

    @Test
    void databaseRejectsACrossMenuParent() throws Exception {
        Session session = superAdmin();
        mockMvc.perform(as(post(BASE), session).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("uid", "menu-a", "name", "A",
                        "locale", "en", "items", List.of())))).andExpect(status().isCreated());
        mockMvc.perform(as(post(BASE), session).contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(Map.of("uid", "menu-b", "name", "B",
                        "locale", "en", "items", List.of())))).andExpect(status().isCreated());

        UUID menuA = jdbcTemplate.queryForObject(
                "select id from menus where uid = 'menu-a'", UUID.class);
        UUID menuB = jdbcTemplate.queryForObject(
                "select id from menus where uid = 'menu-b'", UUID.class);
        UUID parent = UUID.randomUUID();
        jdbcTemplate.update("insert into menu_items (id, menu_id, label, position) values (?, ?, 'Parent', 0)",
                parent, menuA);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "insert into menu_items (id, menu_id, parent_id, label, position) values (?, ?, ?, 'Child', 0)",
                UUID.randomUUID(), menuB, parent))
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void publicMenuHidesItemsWhoseEntryIsNotPublished() throws Exception {
        Session session = superAdmin();
        UUID entryId = createEntry("DRAFT");

        mockMvc.perform(as(post(BASE), session).contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("uid", "public-menu",
                                "name", "Public", "locale", "en", "items", List.of(
                                        Map.of("label", "Blog", "href", "/blog",
                                                "entryId", entryId.toString()),
                                        Map.of("label", "Contact", "href", "/contact"))))))
                .andExpect(status().isCreated());

        mockMvc.perform(get("/api/v1/public/menus/public-menu").param("locale", "en"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(1))
                .andExpect(jsonPath("$.data.items[0].label").value("Contact"));

        jdbcTemplate.update("""
                update entries set status = 'PUBLISHED', published_data = '{"title":"Blog"}'::jsonb
                 where id = ?
                """, entryId);

        mockMvc.perform(get("/api/v1/public/menus/public-menu").param("locale", "en"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.items.length()").value(2));

        mockMvc.perform(get("/api/v1/public/menus/public-menu").param("locale", "fr"))
                .andExpect(status().isNotFound());
        mockMvc.perform(get("/api/v1/public/menus/does-not-exist"))
                .andExpect(status().isNotFound());
    }

    @Test
    void enforcesPermissionsAndAnonymousAccess() throws Exception {
        Session author = sessionFor("author");
        mockMvc.perform(as(post(BASE), author).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Blocked\",\"locale\":\"en\",\"items\":[]}"))
                .andExpect(status().isForbidden());
        mockMvc.perform(get(BASE)).andExpect(status().isUnauthorized());

        Session admin = superAdmin();
        mockMvc.perform(as(get(BASE + "/missing"), admin)).andExpect(status().isNotFound());
        mockMvc.perform(as(post(BASE), admin).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Empty\",\"locale\":\"en\",\"items\":[]}"))
                .andExpect(status().isCreated());
    }

    private UUID createEntry(String status) {
        String uid = "menu-entry-" + UUID.randomUUID().toString().substring(0, 8);
        jdbcTemplate.update("""
                insert into content_types (uid, api_id, name, kind, version, title_field)
                values (?, ?, 'Menu entry type', 'COLLECTION', 1, 'title')
                """, uid, uid);
        UUID typeId = jdbcTemplate.queryForObject(
                "select id from content_types where uid = ?", UUID.class, uid);
        UUID entryId = UUID.randomUUID();
        jdbcTemplate.update("""
                insert into entries (id, content_type_id, translation_group_id, locale, slug,
                                     title, status, data)
                values (?, ?, ?, 'en', ?, 'Blog entry', ?, '{"title":"Blog entry"}'::jsonb)
                """, entryId, typeId, UUID.randomUUID(), "slug-" + uid, status);
        return entryId;
    }

    private static List<Map<String, Object>> nested(int depth) {
        List<Map<String, Object>> items = new ArrayList<>();
        Map<String, Object> current = new LinkedHashMap<>();
        current.put("label", "Level " + depth);
        current.put("href", "/level-" + depth);
        items.add(current);
        for (int level = depth - 1; level >= 1; level--) {
            Map<String, Object> parent = new LinkedHashMap<>();
            parent.put("label", "Level " + level);
            parent.put("href", "/level-" + level);
            parent.put("children", items);
            items = new ArrayList<>(List.of(parent));
        }
        assertThat(items).hasSize(1);
        return items;
    }
}
