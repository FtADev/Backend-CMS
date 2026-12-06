package com.cms.media.mapper;

import com.cms.media.domain.MediaAsset;
import com.cms.media.dto.MediaResponse;
import org.springframework.stereotype.Component;

@Component
public class MediaMapper {

    public MediaResponse toResponse(MediaAsset asset, String url) {
        return new MediaResponse(
                asset.getId(),
                asset.getOriginalFilename(),
                asset.getOriginalFilename(),
                asset.getMediaType().wireValue(),
                asset.getSizeBytes(),
                asset.getMimeType(),
                asset.getAlt(),
                asset.getCaption(),
                asset.getDescription(),
                asset.getVisibility().wireValue(),
                url,
                asset.getWidth(),
                asset.getHeight(),
                asset.getCreatedAt(),
                asset.getUpdatedAt());
    }
}
