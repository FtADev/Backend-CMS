package com.cms.delivery.service;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.safety.Safelist;
import org.springframework.stereotype.Component;

/**
 * Conservative rich-text allowlist. Only formatting markup survives; scripts, event
 * handlers, styles, forms, frames and unsafe URL schemes are removed. Stored JSON is
 * never passed through this class on a write path.
 */
@Component
public class RichTextSanitizer {

    private static final Safelist ALLOWLIST = Safelist.relaxed()
            .removeTags("img", "iframe", "object", "embed", "form", "input", "button",
                    "style", "script", "link", "meta", "video", "audio", "source")
            .removeAttributes(":all", "style", "class", "id", "onerror", "onload",
                    "onclick", "onmouseover")
            .removeProtocols("a", "href", "ftp");

    public String clean(String html) {
        if (html == null || html.isBlank()) {
            return html;
        }
        return Jsoup.clean(html, "", ALLOWLIST,
                new Document.OutputSettings().prettyPrint(false));
    }
}
