package com.faber.api.base.admin.biz;

import com.faber.api.flow.FaFlowDbInit;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import java.io.IOException;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FlowIconMigrationTest {
    @Test
    void initialMenuInsertNamesColumnsAfterBaseSchemaChanges() throws IOException {
        var module = new FaFlowDbInit();
        var updates = new SystemUpdateLogBiz();
        for (String dialect : new String[]{"mysql", "postgre"}) {
            var resource = new ClassPathResource("sql/fa-flow/" + dialect + "/1.0.0_flow_ddl.sql");
            var header = updates.getSqlFileHeader(resource);
            var sql = module.prepareSql(dialect, header.getVer(), header.getSql());
            assertEquals(4, sql.lines().filter(line -> line.startsWith("INSERT INTO ")
                    && line.contains("base_rbac_menu") && line.contains("deleted") && line.contains(" VALUES")).count());
            if ("postgre".equals(dialect)) assertEquals(header.getSql(), sql);
            assertEquals(header.getSql(), module.prepareSql(dialect, 1_000_001L, header.getSql()));
        }
    }

    @Test
    void migratesFormAndProcessIconsInOneVersion() throws IOException {
        var updates = new SystemUpdateLogBiz();
        for (String dialect : new String[]{"mysql", "postgre"}) {
            var resource = new ClassPathResource("sql/fa-flow/" + dialect + "/1.0.8_flow_icon.sql");
            var header = updates.getSqlFileHeader(resource);
            assertEquals(1_000_008L, header.getVer());
            assertTrue(header.getSql().contains("ALTER TABLE flow_form "));
            assertTrue(header.getSql().contains("ALTER TABLE flow_process "));
        }
    }
}
