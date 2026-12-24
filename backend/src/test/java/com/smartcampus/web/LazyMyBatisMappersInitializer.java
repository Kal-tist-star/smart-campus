package com.smartcampus.web;

import org.mybatis.spring.mapper.MapperFactoryBean;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.beans.factory.config.BeanFactoryPostProcessor;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * 测试基建：把 @MapperScan 泄漏进测试上下文的 MapperFactoryBean 全部惰性化。
 *
 * <p>主类 SmartCampusApplication 上的 @MapperScan("com.smartcampus.mapper") 是
 * ImportBeanDefinitionRegistrar，@WebMvcTest 的 TypeExcludeFilter 管不住它——
 * 全部 MapperFactoryBean 会被注册进切片上下文，而切片里没有 SqlSessionFactory，
 * 急切初始化必然失败（Property 'sqlSessionFactory' or 'sqlSessionTemplate' are required）。
 *
 * <p>实现细节：必须注册成「普通」BeanFactoryPostProcessor——它在所有
 * BeanDefinitionRegistryPostProcessor（含 ConfigurationClassPostProcessor 与
 * MapperScannerConfigurer）跑完之后执行，此时 mapper 定义已齐；若注册成
 * BeanDefinitionRegistryPostProcessor 则会先于 @MapperScan 执行而扑空。
 * 切片中被测控制器的依赖一律 @MockBean，真实 Service 实现根本不加载，
 * 没有任何 bean 会请求 mapper，因此它们永不创建，测试全程不触库。
 */
public class LazyMyBatisMappersInitializer
        implements ApplicationContextInitializer<ConfigurableApplicationContext> {

    @Override
    public void initialize(ConfigurableApplicationContext context) {
        context.addBeanFactoryPostProcessor((BeanFactoryPostProcessor) beanFactory -> {
            for (String name : beanFactory.getBeanDefinitionNames()) {
                BeanDefinition definition = beanFactory.getBeanDefinition(name);
                if (MapperFactoryBean.class.getName().equals(definition.getBeanClassName())) {
                    definition.setLazyInit(true);
                }
            }
        });
    }
}
