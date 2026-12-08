package com.cms.menu.repository;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Menu rows and their flat item rows. Tree assembly belongs to the service. */
@Repository
public class MenuRepository {

    private final JdbcTemplate jdbc;

    public MenuRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public List<MenuRow> findAll(String locale) {
        String sql = """
                select id, uid, name, description, locale, version, updated_at
                  from menus
                """ + (locale == null ? "" : " where locale = ?") + " order by name asc, uid asc";
        return locale == null
                ? jdbc.query(sql, this::mapMenu)
                : jdbc.query(sql, this::mapMenu, locale);
    }

    public Optional<MenuRow> findByUid(String uid) {
        return jdbc.query("""
                select id, uid, name, description, locale, version, updated_at
                  from menus where uid = ?
                """, this::mapMenu, uid).stream().findFirst();
    }

    /** Serializes tree replacement and metadata updates for one menu. */
    public Optional<MenuRow> findForUpdate(String uid) {
        return jdbc.query("""
                select id, uid, name, description, locale, version, updated_at
                  from menus where uid = ? for update
                """, this::mapMenu, uid).stream().findFirst();
    }

    public boolean existsByUid(String uid) {
        Boolean exists = jdbc.queryForObject(
                "select exists(select 1 from menus where uid = ?)", Boolean.class, uid);
        return Boolean.TRUE.equals(exists);
    }

    public void insert(MenuRow row) {
        jdbc.update("""
                        insert into menus (id, uid, name, description, locale, version)
                        values (?, ?, ?, ?, ?, 0)
                        """,
                row.id(), row.uid(), row.name(), row.description(), row.locale());
    }

    public int updateMetadata(UUID id, String name, String description, String locale,
                              long expectedVersion) {
        return jdbc.update("""
                        update menus
                           set name = ?, description = ?, locale = ?,
                               version = version + 1, updated_at = now()
                         where id = ? and version = ?
                        """,
                name, description, locale, id, expectedVersion);
    }

    public int touch(UUID id, long expectedVersion) {
        return jdbc.update("""
                        update menus set version = version + 1, updated_at = now()
                         where id = ? and version = ?
                        """, id, expectedVersion);
    }

    public int delete(UUID id) {
        return jdbc.update("delete from menus where id = ?", id);
    }

    public List<ItemRow> items(UUID menuId) {
        return jdbc.query("""
                select id, menu_id, parent_id, label, href, entry_id, position
                  from menu_items where menu_id = ? order by position asc, id asc
                """, this::mapItem, menuId);
    }

    public void deleteItems(UUID menuId) {
        jdbc.update("delete from menu_items where menu_id = ?", menuId);
    }

    public void insertItem(UUID id, UUID menuId, UUID parentId, String label, String href,
                           UUID entryId, int position) {
        jdbc.update("""
                        insert into menu_items
                            (id, menu_id, parent_id, label, href, entry_id, position)
                        values (?, ?, ?, ?, ?, ?, ?)
                        """, id, menuId, parentId, label, href, entryId, position);
    }

    public boolean entryExists(UUID entryId) {
        Boolean exists = jdbc.queryForObject(
                "select exists(select 1 from entries where id = ?)", Boolean.class, entryId);
        return Boolean.TRUE.equals(exists);
    }

    /**
     * Public delivery uses this read-only batch probe instead of the entry module's API.
     * Callers resolve all menu references in one query rather than one query per item.
     */
    public Set<UUID> publishedEntryIds(Collection<UUID> entryIds) {
        if (entryIds.isEmpty()) {
            return Set.of();
        }
        String placeholders = String.join(",", java.util.Collections.nCopies(entryIds.size(), "?"));
        return new HashSet<>(jdbc.query("""
                        select id from entries
                         where id in (%s) and status = 'PUBLISHED' and published_data is not null
                        """.formatted(placeholders),
                (rs, rowNum) -> rs.getObject("id", UUID.class),
                entryIds.toArray()));
    }

    private MenuRow mapMenu(ResultSet rs, int index) throws SQLException {
        return new MenuRow(rs.getObject("id", UUID.class), rs.getString("uid"),
                rs.getString("name"), rs.getString("description"), rs.getString("locale"),
                rs.getLong("version"), rs.getTimestamp("updated_at").toInstant());
    }

    private ItemRow mapItem(ResultSet rs, int index) throws SQLException {
        return new ItemRow(rs.getObject("id", UUID.class), rs.getObject("menu_id", UUID.class),
                rs.getObject("parent_id", UUID.class), rs.getString("label"),
                rs.getString("href"), rs.getObject("entry_id", UUID.class),
                rs.getInt("position"));
    }

    public record MenuRow(UUID id, String uid, String name, String description, String locale,
                          long version, Instant updatedAt) {
    }

    public record ItemRow(UUID id, UUID menuId, UUID parentId, String label, String href,
                          UUID entryId, int position) {
    }
}
