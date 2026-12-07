package io.zmonit.cmdb.service;

import io.zmonit.cmdb.auth.CurrentUser;
import io.zmonit.cmdb.common.ApiException;
import io.zmonit.cmdb.config.EsProperties;
import io.zmonit.cmdb.repo.EsPortalRepository;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 帮助中心与个人消息设置（FR-ES-10~12）。
 *
 * <p>帮助中心是只读检索：命中知识不生成工单，未命中由用户自己决定是否报障，
 * 禁止在检索结果里塞「一键转工单」的隐式入口（会把知识检索变成报障漏斗）。</p>
 */
@Service
public class EsHelpService {

    private final EsPortalRepository esRepository;
    private final EsProperties props;

    public EsHelpService(EsPortalRepository esRepository, EsProperties props) {
        this.esRepository = esRepository;
        this.props = props;
    }

    public List<EsPortalRepository.KbRow> search(CurrentUser user, String keyword) {
        requireEmployee(user);
        return esRepository.searchKb(keyword, props.getListLimit());
    }

    public EsPortalRepository.SettingRow setting(CurrentUser user) {
        requireEmployee(user);
        // 未设置过时返回默认全开，避免前端拿不到对象还要判空
        return esRepository.setting(user.id())
                .orElse(new EsPortalRepository.SettingRow(true, true, true));
    }

    public EsPortalRepository.SettingRow saveSetting(CurrentUser user,
                                                     EsPortalRepository.SettingRow setting) {
        requireEmployee(user);
        if (setting == null) {
            throw ApiException.badRequest("缺少设置内容");
        }
        esRepository.saveSetting(user.id(), setting);
        return setting;
    }

    private void requireEmployee(CurrentUser user) {
        if (user == null || !user.hasPermission("ticket:view")) {
            throw ApiException.forbidden("缺少权限：ticket:view");
        }
    }
}
