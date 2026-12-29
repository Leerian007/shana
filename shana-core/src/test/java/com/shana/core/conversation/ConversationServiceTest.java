package com.shana.core.conversation;

import com.shana.common.api.ErrorCode;
import com.shana.common.exception.BusinessException;
import com.shana.core.identity.PersonalPrincipal;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ConversationServiceTest {

    private final ConversationService conversations = new ConversationService(
            new DefaultListableBeanFactory().getBeanProvider(ConversationRegistry.class));

    @Test
    void sameOwnerHasIndependentChannelWindows() {
        var web = conversations.open(PersonalPrincipal.web(), "personal");
        var openAi = conversations.open(PersonalPrincipal.openAi(), "personal");
        var qq = conversations.open(PersonalPrincipal.qq(20001), "qq:private:20001");

        assertThat(web.principal().userId()).isEqualTo(openAi.principal().userId()).isEqualTo(qq.principal().userId());
        assertThat(web.storageId()).isNotEqualTo(web.externalId()).isNotEqualTo(openAi.storageId());
        assertThat(conversations.open(PersonalPrincipal.web(), "personal")).isEqualTo(web);
    }

    @Test
    void rejectsReservedIdsAndAnotherQqAccount() {
        assertThatThrownBy(() -> conversations.open(PersonalPrincipal.web(), "QQ:GROUP:30001"))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
        assertThatThrownBy(() -> conversations.open(PersonalPrincipal.openAi(), "qq:private:20001"))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        assertThatThrownBy(() -> conversations.open(PersonalPrincipal.qq(20001), "qq:private:20002"))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.FORBIDDEN));
        var storageId = conversations.open(PersonalPrincipal.web(), "test").storageId();
        assertThatThrownBy(() -> conversations.open(PersonalPrincipal.web(), storageId))
                .isInstanceOfSatisfying(BusinessException.class,
                        exception -> assertThat(exception.getErrorCode()).isEqualTo(ErrorCode.BAD_REQUEST));
    }
}
