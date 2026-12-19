package com.faber.api.flow;

import com.faber.core.config.dbinit.DbInit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
public class FaFlowDbInit implements DbInit {

    @Override
    public String getNo() {
        return "fa-flow";
    }

    @Override
    public String prepareSql(String databaseType, long version, String sql) {
        if (!"mysql".equals(databaseType) || version != 1_000_000L) return sql;
        // 旧版初始化未声明菜单列，fa-base 后续新增的列由数据库填充默认值。
        return sql.replace("INSERT INTO `base_rbac_menu` VALUES",
                "INSERT INTO `base_rbac_menu` (`id`, `parent_id`, `scope`, `name`, `sort`, `level`, `icon`, "
                        + "`status`, `link_type`, `link_url`, `crt_time`, `crt_user`, `crt_name`, `crt_host`, "
                        + "`upd_time`, `upd_user`, `upd_name`, `upd_host`, `deleted`) VALUES");
    }

    @Override
    public String getName() {
        return "流程模块";
    }

}
