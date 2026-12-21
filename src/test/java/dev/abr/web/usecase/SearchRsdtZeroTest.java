package dev.abr.web.usecase;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import dev.abr.web.rsdt.RsdtMapper;
import dev.abr.web.search.RsdtSearchCriteria;
import java.util.List;
import org.junit.jupiter.api.Test;

/** 一覧の SQL を実行する回数（DB は使わず、Mapper の代わりを渡す） */
class SearchRsdtZeroTest {

  private final RsdtMapper mapper = mock(RsdtMapper.class);
  private final SearchRsdt search = new SearchRsdt(mapper);

  @Test
  void 件数が0なら一覧のSQLを実行しない() {
    when(mapper.count(any())).thenReturn(0L);

    assertThat(search.call(RsdtSearchCriteria.EMPTY, 999, 15))
        .isEqualTo(new SearchRsdtResult(List.of(), 0, 1, 1));
    verify(mapper, never()).search(any(), anyInt(), anyInt());
  }

  @Test
  void 件数が1以上なら一覧のSQLを1回実行する() {
    when(mapper.count(any())).thenReturn(1L);

    search.call(RsdtSearchCriteria.EMPTY, 1, 15);

    verify(mapper).search(RsdtSearchCriteria.EMPTY, 0, 15);
  }

  @Test
  void 件数が0でもperPageが0なら例外() {
    assertThatThrownBy(() -> search.call(RsdtSearchCriteria.EMPTY, 1, 0))
        .isInstanceOf(IllegalArgumentException.class);
  }
}
