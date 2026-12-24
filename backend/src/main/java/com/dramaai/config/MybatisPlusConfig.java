package com.dramaai.config;

import org.mybatis.spring.annotation.MapperScan;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@MapperScan("com.dramaai.mapper")
public class MybatisPlusConfig {
}
