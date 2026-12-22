package com.yu.omitless.auth.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.QueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yu.omitless.auth.domain.dto.LoginDTO;
import com.yu.omitless.auth.domain.dto.RegisterDTO;
import com.yu.omitless.auth.domain.entity.AppUser;
import com.yu.omitless.auth.mapper.AppUserMapper;
import com.yu.omitless.auth.policy.PasswordPolicy;
import com.yu.omitless.auth.service.AuthService;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.common.model.UserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;

/**
 * 用户注册、凭证校验与用户状态查询
 *
 * @author elonlo
 * @since 0.1.0
 */
@Service
public class AuthServiceImpl extends ServiceImpl<AppUserMapper, AppUser> implements AuthService {

    private static final Logger log = LoggerFactory.getLogger(AuthServiceImpl.class);

    private final PasswordEncoder passwordEncoder;

    private final PasswordPolicy passwordPolicy;

    public AuthServiceImpl(PasswordEncoder passwordEncoder, PasswordPolicy passwordPolicy) {
        this.passwordEncoder = passwordEncoder;
        this.passwordPolicy = passwordPolicy;
    }

    /**
     * 检查密码与用户名并创建用户, 密码以哈希形式保存, 返回插入后带 ID 的用户主体
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public UserPrincipal register(RegisterDTO dto) {
        String username = normalize(dto.getUsername());
        // 先查密码再查重, 不合规的密码不必走一次数据库查询
        passwordPolicy.check(username, dto.getPassword());
        if (find(username) != null) {
            throw new BusinessException(ErrorCodeEnum.BUSINESS_INVALID, "该用户名已被注册，换一个试试");
        }
        AppUser user = new AppUser();
        user.setUsername(username);
        user.setPasswordHash(passwordEncoder.encode(dto.getPassword()));
        user.setEnabled(true);
        try {
            baseMapper.insert(user);
        } catch (DuplicateKeyException error) {
            // 同名并发注册都能通过上面的查询, 后插入的一方由 LOWER(username) 唯一索引拦下
            throw new BusinessException(ErrorCodeEnum.BUSINESS_INVALID, "该用户名已被注册，换一个试试");
        }
        log.info("注册成功 userId={}", user.getId());
        return new UserPrincipal(user.getId(), user.getUsername());
    }

    /**
     * 按未注册、密码错误、账号停用分别提示, 只有密码错误计入登录失败次数
     */
    @Override
    public UserPrincipal authenticate(LoginDTO dto) {
        AppUser user = find(normalize(dto.getUsername()));
        // 注册接口本来就会提示用户名已被注册, 登录时笼统提示挡不住账号探测, 不如直接告诉用户
        if (user == null) {
            throw new BusinessException(ErrorCodeEnum.RESOURCE_NOT_FOUND, "该用户名还没有注册");
        }
        if (dto.getPassword().getBytes(StandardCharsets.UTF_8).length > PasswordPolicy.MAX_BYTES
                || !passwordEncoder.matches(dto.getPassword(), user.getPasswordHash())) {
            throw new BusinessException(ErrorCodeEnum.USER_UNAUTHORIZED, "密码错误，请重新输入");
        }
        // 密码正确才提示停用, 输错密码的人看不到账号状态
        if (!Boolean.TRUE.equals(user.getEnabled())) {
            throw new BusinessException(ErrorCodeEnum.USER_FORBIDDEN, "该账号已停用");
        }
        return new UserPrincipal(user.getId(), user.getUsername());
    }

    /**
     * 重新查询用户, 不存在或已禁用时拒绝访问
     */
    @Override
    public UserPrincipal getCurrent(Long userId) {
        AppUser user = baseMapper.selectById(userId);
        if (user == null || !Boolean.TRUE.equals(user.getEnabled())) {
            throw new BusinessException(ErrorCodeEnum.USER_UNAUTHORIZED, "登录状态已失效，请重新登录");
        }
        return new UserPrincipal(user.getId(), user.getUsername());
    }

    /**
     * 按用户名查询用户, 不区分大小写
     */
    private AppUser find(String username) {
        // 与数据库 LOWER(username) 唯一索引的比较规则保持一致
        return baseMapper.selectOne(new QueryWrapper<AppUser>().apply("LOWER(username) = LOWER({0})", username));
    }

    /**
     * 去除用户名首尾空白, 保证存储与匹配使用同一口径
     */
    private String normalize(String username) {
        return username == null ? null : username.trim();
    }
}
