package com.codewalnut.catalog;

import static org.springframework.data.domain.Sort.Direction.ASC;

import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.index.Index;

@Configuration
class CatalogIndexConfiguration {
    @Bean
    ApplicationRunner createSearchIndexes(MongoTemplate mongo) {
        return args -> {
            var indexes = mongo.indexOps(Product.class);
            indexes.createIndex(new Index()
                .on("active", ASC)
                .on("nameKey", ASC)
                .on("id", ASC)
                .named("active_nameKey_id"));
            indexes.createIndex(new Index()
                .on("active", ASC)
                .on("category", ASC)
                .on("nameKey", ASC)
                .on("id", ASC)
                .named("active_category_nameKey_id"));
        };
    }
}
