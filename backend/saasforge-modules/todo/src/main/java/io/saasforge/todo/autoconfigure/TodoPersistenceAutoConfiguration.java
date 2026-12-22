package io.saasforge.todo.autoconfigure;

import com.baomidou.mybatisplus.autoconfigure.MybatisPlusAutoConfiguration;
import io.saasforge.todo.adapter.persistence.mybatis.MybatisPlusTodoRepository;
import io.saasforge.todo.adapter.persistence.mybatis.TodoItemMapper;
import io.saasforge.todo.port.TodoRepository;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.session.SqlSessionFactory;
import org.mybatis.spring.mapper.MapperScannerConfigurer;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;

@AutoConfiguration(after = MybatisPlusAutoConfiguration.class)
@ConditionalOnClass({
        SqlSessionFactory.class,
        TodoItemMapper.class
})
@ConditionalOnBean(SqlSessionFactory.class)
public class TodoPersistenceAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean(TodoItemMapper.class)
    public static MapperScannerConfigurer todoMapperScannerConfigurer() {
        MapperScannerConfigurer configurer = new MapperScannerConfigurer();
        configurer.setBasePackage("io.saasforge.todo.adapter.persistence.mybatis");
        configurer.setAnnotationClass(Mapper.class);
        return configurer;
    }

    @Bean
    @ConditionalOnMissingBean(TodoRepository.class)
    public TodoRepository todoRepository(TodoItemMapper todoItemMapper) {
        return new MybatisPlusTodoRepository(todoItemMapper);
    }
}
