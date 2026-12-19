package com.faber.api.flow;

import com.aizuda.bpm.engine.FlowLongEngine;
import com.aizuda.bpm.engine.core.FlowCreator;
import com.aizuda.bpm.engine.entity.FlwInstance;
import com.aizuda.bpm.engine.core.enums.InstanceState;
import com.aizuda.bpm.spring.autoconfigure.FlowLongAutoConfiguration;
import com.alibaba.druid.pool.DruidDataSource;
import com.alibaba.druid.spring.boot4.autoconfigure.DruidDataSourceAutoConfigure;
import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.faber.api.base.admin.entity.Department;
import com.faber.api.base.admin.mapper.DepartmentMapper;
import com.faber.api.flow.manage.config.FaFlowLongConfig;
import com.faber.core.config.mybatis.MybatisPlusConfig;
import com.faber.core.config.mybatis.utils.WrapperUtils;
import com.faber.core.config.redis.FaRedisCache;
import com.faber.core.constant.FaSetting;
import com.faber.core.context.BaseContextHandler;
import com.faber.core.context.TenantContext;
import com.faber.core.vo.query.QueryParams;
import com.github.pagehelper.PageHelper;
import com.github.pagehelper.autoconfigure.PageHelperAutoConfiguration;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.session.SqlSessionFactory;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mybatis.spring.SqlSessionTemplate;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.util.HashMap;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/** 使用已初始化 FlowLong 表的独立测试库，业务数据在事务中回滚。 */
@EnabledIfEnvironmentVariable(named = "FA_TEST_MYSQL_URL", matches = "jdbc:mysql://127[.]0[.]0[.]1:[0-9]+/.+")
@EnabledIfEnvironmentVariable(named = "FA_TEST_POSTGRE_URL", matches = "jdbc:postgresql://127[.]0[.]0[.]1:[0-9]+/.+")
@EnabledIfEnvironmentVariable(named = "FA_TEST_DB_PASSWORD", matches = ".+")
class DatabaseFlowCompatibilityTest {
    interface JoinedMapper {
        String SQL = """
                select d.id from base_department d join fa_test_filter f on d.id=f.id
                where d.deleted = ${logicNotDeleted} order by d.id desc
                """;
        @Select(SQL)
        List<String> rows();

        @Select(SQL)
        List<String> page(Page<String> page);
    }

    @ParameterizedTest
    @CsvSource({"mysql,root,FA_TEST_MYSQL_URL", "postgre,postgres,FA_TEST_POSTGRE_URL"})
    void verifiesDatabaseStack(String db, String user, String urlKey) {
        String url = System.getenv(urlKey);
        new ApplicationContextRunner()
                .withPropertyValues("spring.datasource.url=" + url, "spring.datasource.username=" + user,
                        "spring.datasource.password=" + System.getenv("FA_TEST_DB_PASSWORD"),
                        "spring.datasource.type=com.alibaba.druid.pool.DruidDataSource")
                .withConfiguration(AutoConfigurations.of(DataSourceAutoConfiguration.class,
                        DruidDataSourceAutoConfigure.class, MybatisPlusAutoConfiguration.class,
                        PageHelperAutoConfiguration.class, FlowLongAutoConfiguration.class))
                .withUserConfiguration(MybatisPlusConfig.class, FaFlowLongConfig.class)
                .withBean(FaRedisCache.class, () -> mock(FaRedisCache.class))
                .withBean(FaSetting.class, () -> {
                    var settings = new FaSetting();
                    var tenant = new FaSetting.Tenant();
                    tenant.setEnabled(true);
                    settings.setTenant(tenant);
                    return settings;
                })
                .run(context -> {
                    assertNull(context.getStartupFailure());
                    var source = context.getBean(DataSource.class);
                    assertInstanceOf(DruidDataSource.class, source);
                    var factory = context.getBean(SqlSessionFactory.class);
                    assertEquals(db, factory.getConfiguration().getDatabaseId());
                    factory.getConfiguration().addMapper(JoinedMapper.class);
                    var session = new SqlSessionTemplate(factory);
                    var jdbc = new JdbcTemplate(source);
                    var tx = new TransactionTemplate(new DataSourceTransactionManager(source));
                    BaseContextHandler.setUserId("2");
                    TenantContext.setTenantId("alpha");
                    try {
                        String key = UUID.randomUUID().toString();
                        tx.executeWithoutResult(status -> {
                            verifyPagination(session, jdbc);
                            verifyApproval(context.getBean(FlowLongEngine.class), key);
                            assertEquals(1, jdbc.queryForObject("select count(*) from flw_process where process_key=?",
                                    Integer.class, key));
                            status.setRollbackOnly();
                        });
                        assertEquals(0, jdbc.queryForObject("select count(*) from flw_process where process_key=?",
                                Integer.class, key));
                    } finally {
                        BaseContextHandler.remove();
                    }
                });
    }

    private void verifyPagination(SqlSessionTemplate session, JdbcTemplate jdbc) {
        jdbc.execute("create temporary table base_department(id varchar(20) primary key, tenant_id varchar(20), deleted boolean)");
        jdbc.execute("create temporary table fa_test_filter(id varchar(20) primary key)");
        jdbc.update("""
                insert into base_department values ('1','alpha',false),('2','beta',false),
                ('3','alpha',true),('4','alpha',false),('5','alpha',false),('6','alpha',false)
                """);
        jdbc.update("insert into fa_test_filter values ('1'),('2'),('3'),('4'),('5')");
        var mapper = session.getMapper(JoinedMapper.class);
        var helper = PageHelper.<String>startPage(2, 2).doSelectPageInfo(mapper::rows);
        assertEquals(3, helper.getTotal());
        assertEquals(List.of("1"), helper.getList());
        var page = new Page<String>(1, 2);
        assertEquals(List.of("5", "4"), mapper.page(page));
        assertEquals(3, page.getTotal());
        var departments = session.getMapper(DepartmentMapper.class);
        assertEquals(4L, departments.selectCount(new QueryWrapper<Department>()));
        var params = new QueryParams();
        params.getQuery().put("id#$min", "4");
        params.setSorter("id   ASC");
        var wrapper = WrapperUtils.parseQuery(params, Department.class).select("id");
        assertEquals(List.of("4", "5", "6"), departments.selectObjs(wrapper));
        assertEquals(0, departments.delete(new QueryWrapper<Department>().eq("id", "2")));
        assertEquals(1, departments.delete(new QueryWrapper<Department>().eq("id", "4")));
        assertEquals(List.of("5", "1"), mapper.rows());
        assertEquals(Boolean.TRUE, jdbc.queryForObject("select deleted from base_department where id='4'", Boolean.class));
        TenantContext.setTenantId("beta");
        assertEquals(List.of("2"), mapper.rows());
        TenantContext.setTenantId("alpha");
    }

    private void verifyApproval(FlowLongEngine engine, String key) {
        String model = """
                {"name":"approval","key":"%s","nodeConfig":{"nodeName":"start","nodeKey":"start","type":0,
                 "childNode":{"nodeName":"approve","nodeKey":"approve","type":1,"setType":1,"examineMode":1,
                 "nodeAssigneeList":[{"id":"3","name":"reviewer"}],
                 "childNode":{"nodeName":"end","nodeKey":"end","type":-1}}}}
                """.formatted(key);
        var creator = FlowCreator.of("alpha", "2", "author");
        Long processId = engine.processService().deploy(null, model, creator, true, process -> {});
        var instance = engine.startInstanceById(processId, creator, new HashMap<>(), false,
                () -> FlwInstance.of(key)).orElseThrow();
        var query = engine.queryService();
        var tasks = query.getTasksByInstanceId(instance.getId());
        assertEquals(1, tasks.size());
        var taskId = tasks.get(0).getId();
        var actors = query.getTaskActorsByTaskId(taskId);
        assertEquals(1, actors.size());
        assertEquals("3", actors.get(0).getActorId());
        assertTrue(engine.executeTask(taskId, FlowCreator.of("alpha", "3", "reviewer"), new HashMap<>()));
        assertTrue(query.getTasksByInstanceId(instance.getId()).isEmpty());
        assertNotNull(query.getHistTask(taskId));
        assertNull(query.getInstance(instance.getId()));
        assertTrue(InstanceState.complete.eq(query.getHistInstance(instance.getId()).getInstanceState()));
    }
}
