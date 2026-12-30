package com.healix.core.media.mapper;

import com.healix.core.media.domain.MediaFile;
import java.util.Collection;
import java.util.List;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;

@Mapper
public interface MediaFileMapper {

    int insert(MediaFile row);

    MediaFile findById(@Param("id") String id);

    List<MediaFile> listByIds(@Param("ids") Collection<String> ids);
}
