package com.cms.delivery.dto;

import com.cms.common.response.PageResponse;

public record DeliveryPage(PageResponse<PublicDocumentResponse> body, String etag, String locale) {
}
