package com.qinhu.oasis.interpreter.service;

import com.qinhu.oasis.common.constant.InterpreterStatus;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.interpreter.dto.InterpreterOrderVO;
import com.qinhu.oasis.interpreter.entity.InterpreterProfile;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.interpreter.service.impl.InterpreterServiceImpl;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class InterpreterOrderFilterTest {
    @Mock InterpreterOrderMapper orders;
    @Mock InterpreterProfileMapper profiles;
    @Mock SysUserMapper users;
    @Mock I18nUtil i18n;
    @InjectMocks InterpreterServiceImpl service;

    @Test void pendingCancellationFilterPaginatesInDatabase() {
        InterpreterProfile profile = new InterpreterProfile();
        profile.setUserId(26L);
        profile.setStatus(InterpreterStatus.APPROVED);
        when(profiles.selectByUserId(26L)).thenReturn(profile);
        InterpreterOrderVO vo = new InterpreterOrderVO();
        vo.setStatus(7);
        when(orders.selectByInterpreterIdAndStatus(26L, 7, 10, 10)).thenReturn(List.of(vo));
        when(orders.countByInterpreterIdAndStatus(26L, 7)).thenReturn(11L);
        var page = service.listReceivedOrders(26L, 7, 2, 10);
        assertThat(page.getTotal()).isEqualTo(11L);
        assertThat(page.getList()).hasSize(1);
        verify(orders).selectByInterpreterIdAndStatus(26L, 7, 10, 10);
        verify(orders, never()).selectByInterpreterId(26L, 10, 10);
    }
}
