package com.cms.contenttype.domain;

import java.util.List;
import java.util.Set;

/** The 22 field types from the frontend's `types/content.ts` (`FIELD_TYPES`). */
public final class FieldCatalog {

    public static final String TEXT = "Text";
    public static final String TEXTAREA = "Textarea";
    public static final String RICH_TEXT = "Rich Text";
    public static final String NUMBER = "Number";
    public static final String DECIMAL = "Decimal";
    public static final String BOOLEAN = "Boolean";
    public static final String DATE = "Date";
    public static final String DATE_TIME = "DateTime";
    public static final String EMAIL = "Email";
    public static final String URL = "URL";
    public static final String COLOR = "Color";
    public static final String SELECT = "Select";
    public static final String MULTI_SELECT = "Multi-select";
    public static final String RADIO = "Radio";
    public static final String CHECKBOX = "Checkbox";
    public static final String MEDIA = "Media";
    public static final String MULTIPLE_MEDIA = "Multiple Media";
    public static final String RELATION = "Relation";
    public static final String JSON = "JSON";
    public static final String UID = "UID";
    public static final String COMPONENT = "Component";
    public static final String DYNAMIC_ZONE = "Dynamic Zone";

    public static final List<String> TYPES = List.of(
            TEXT, TEXTAREA, RICH_TEXT, NUMBER, DECIMAL, BOOLEAN, DATE, DATE_TIME,
            EMAIL, URL, COLOR, SELECT, MULTI_SELECT, RADIO, CHECKBOX, MEDIA,
            MULTIPLE_MEDIA, RELATION, JSON, UID, COMPONENT, DYNAMIC_ZONE);

    public static final Set<String> TYPE_SET = Set.copyOf(TYPES);

    public static final Set<String> OPTION_TYPES = Set.of(SELECT, MULTI_SELECT, RADIO, CHECKBOX);

    public static final Set<String> NUMERIC_TYPES = Set.of(NUMBER, DECIMAL);

    public static final Set<String> TEXT_LIMIT_TYPES =
            Set.of(TEXT, TEXTAREA, RICH_TEXT, EMAIL, URL, UID, COLOR);

    public static final Set<String> MEDIA_TYPES = Set.of(MEDIA, MULTIPLE_MEDIA);

    public static final Set<String> MEDIA_KINDS = Set.of("Image", "Document", "Video", "Audio");

    private FieldCatalog() {
    }
}
