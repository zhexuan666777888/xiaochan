package io.github.xiaocan.tasks;

import com.baomidou.mybatisplus.extension.conditions.query.LambdaQueryChainWrapper;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.service.UserService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import java.util.Optional;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminAccountInitializerTest {
    @Test
    @SuppressWarnings("unchecked")
    void freshInstallDoesNotCreateAnAccountWithAPubliclyKnownPassword() {
        UserService users = mock(UserService.class);
        LambdaQueryChainWrapper<UserEntity> query = mock(LambdaQueryChainWrapper.class, RETURNS_SELF);
        when(users.lambdaQuery()).thenReturn(query);
        doReturn(query).when(query).eq(any(), any());
        when(query.oneOpt()).thenReturn(Optional.empty());
        new AdminAccountInitializer(users).run(null);
        verify(users, never()).save(any());
        verify(users, never()).updateById(any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void explicitlyConfiguredPasswordIsHashedForNewAccount() {
        UserService users = mock(UserService.class);
        LambdaQueryChainWrapper<UserEntity> query = mock(LambdaQueryChainWrapper.class, RETURNS_SELF);
        when(users.lambdaQuery()).thenReturn(query);
        doReturn(query).when(query).eq(any(), any());
        when(query.oneOpt()).thenReturn(Optional.empty());
        AdminAccountInitializer initializer = new AdminAccountInitializer(users);
        ReflectionTestUtils.setField(initializer, "initialPassword", "test-only-bootstrap-password");
        initializer.run(null);
        var saved = org.mockito.ArgumentCaptor.forClass(UserEntity.class);
        verify(users).save(saved.capture());
        assertEquals("admin", saved.getValue().getUsername());
        assertTrue(cn.hutool.crypto.digest.BCrypt.checkpw("test-only-bootstrap-password", saved.getValue().getPasswordHash()));
        assertFalse(cn.hutool.crypto.digest.BCrypt.checkpw("admin123456", saved.getValue().getPasswordHash()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void existingAdministratorIsNotOverwrittenByBootstrapConfiguration() {
        UserService users = mock(UserService.class);
        LambdaQueryChainWrapper<UserEntity> query = mock(LambdaQueryChainWrapper.class, RETURNS_SELF);
        when(users.lambdaQuery()).thenReturn(query);
        doReturn(query).when(query).eq(any(), any());
        UserEntity admin = new UserEntity(); admin.setId(1); admin.setUsername("admin");
        when(query.oneOpt()).thenReturn(Optional.of(admin));
        AdminAccountInitializer initializer = new AdminAccountInitializer(users);
        ReflectionTestUtils.setField(initializer, "initialPassword", "test-only-bootstrap-password");
        initializer.run(null);
        verify(users, never()).save(any());
        verify(users, never()).updateById(any());
    }
}
