package com.ebook.backend.recommend;

import java.util.List;

/** 基于好友购书图谱的推荐服务契约。 */
public interface RecommendService {

    /** 查询指定用户的 1~2 度好友已购但本人未购的图书，并补充书城元数据。 */
    List<RecommendedBookResponse> recommendForUser(String username, int limit);
}
