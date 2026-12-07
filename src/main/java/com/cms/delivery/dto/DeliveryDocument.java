package com.cms.delivery.dto;

public record DeliveryDocument(PublicDocumentResponse body, String etag, String locale) {
}
