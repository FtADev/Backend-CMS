package com.cms.component.service;

import com.cms.common.exception.ApiException;
import com.cms.common.exception.ErrorCode;
import com.cms.contenttype.domain.ContentTypeKind;
import com.cms.contenttype.dto.ComponentUsageResponse;
import com.cms.contenttype.dto.ContentTypeResponse;
import com.cms.contenttype.dto.CreateContentTypeRequest;
import com.cms.contenttype.dto.FieldRequest;
import com.cms.contenttype.dto.UpdateContentTypeRequest;
import com.cms.contenttype.service.ContentTypeService;
import com.cms.security.service.Authorities.CurrentUser;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Set;

/**
 * Component administration. Components are schemas with {@code kind = COMPONENT}, so the
 * shared schema service owns persistence, versioning and the cycle/depth guards.
 */
@Service
public class ComponentService {

    private static final Set<ContentTypeKind> COMPONENTS = Set.of(ContentTypeKind.COMPONENT);

    private final ContentTypeService contentTypes;

    public ComponentService(ContentTypeService contentTypes) {
        this.contentTypes = contentTypes;
    }

    @Transactional(readOnly = true)
    public List<ContentTypeResponse> list(String search) {
        return contentTypes.list(COMPONENTS, search);
    }

    @Transactional(readOnly = true)
    public ContentTypeResponse get(String uid) {
        return contentTypes.get(uid, COMPONENTS);
    }

    @Transactional
    public ContentTypeResponse create(CreateContentTypeRequest request, CurrentUser actor) {
        if (request.kind() != null && !request.kind().isBlank()
                && !ContentTypeKind.COMPONENT.wire().equalsIgnoreCase(request.kind())) {
            throw new ApiException(ErrorCode.SCHEMA_INVALID,
                    "The component endpoint only accepts kind 'Component'.");
        }
        return contentTypes.create(ContentTypeKind.COMPONENT, request, actor);
    }

    @Transactional
    public ContentTypeResponse update(String uid, UpdateContentTypeRequest request, CurrentUser actor) {
        return contentTypes.update(uid, request, COMPONENTS, actor);
    }

    @Transactional
    public ContentTypeResponse replaceFields(String uid, List<FieldRequest> fields, CurrentUser actor) {
        return contentTypes.replaceFields(uid, fields, COMPONENTS, actor);
    }

    @Transactional
    public void delete(String uid) {
        contentTypes.delete(uid, COMPONENTS);
    }

    @Transactional(readOnly = true)
    public ComponentUsageResponse usage(String uid) {
        return contentTypes.componentUsage(uid);
    }
}
