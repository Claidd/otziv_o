package com.hunt.otziv.common_billing.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

class CommonBillingReconciliationFailureStoreTest {

    @Test
    void blockedRowsAreSkippedAndFailureCodesAreBounded() {
        NamedParameterJdbcTemplate jdbc = org.mockito.Mockito.mock(NamedParameterJdbcTemplate.class);
        CommonBillingReconciliationFailureStore store = new CommonBillingReconciliationFailureStore(jdbc);
        when(jdbc.query(anyString(), any(MapSqlParameterSource.class),
                any(org.springframework.jdbc.core.RowMapper.class))).thenReturn(List.of(1));

        assertThat(store.shouldAttemptDuplicateAccount(7L)).isFalse();

        store.recordDuplicateAccountFailure(7L, "unsafe value with spaces and secrets");

        ArgumentCaptor<MapSqlParameterSource> params = ArgumentCaptor.forClass(MapSqlParameterSource.class);
        verify(jdbc).update(anyString(), params.capture());
        assertThat(params.getValue().getValue("failureCode")).isEqualTo("RuntimeException");
        assertThat(params.getValue().getValue("resourceId")).isEqualTo(7L);
    }
}
