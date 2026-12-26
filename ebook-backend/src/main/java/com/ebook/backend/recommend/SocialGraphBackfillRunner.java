package com.ebook.backend.recommend;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 后端启动时自动将 MySQL 真实账号与非取消订单回填到 Neo4j，保证图库与业务库一致。 */
@Component
@Profile("!test")
public class SocialGraphBackfillRunner implements ApplicationRunner {

    private static final Logger LOG = LoggerFactory.getLogger(SocialGraphBackfillRunner.class);

    private final SocialGraphService socialGraphService;

    public SocialGraphBackfillRunner(SocialGraphService socialGraphService) {
        this.socialGraphService = socialGraphService;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            socialGraphService.backfillFromBusinessData();
        } catch (Exception error) {
            LOG.warn("启动时回填 Neo4j 图谱失败（可能处于独立容器模式）: {}", error.getMessage());
        }
    }
}
