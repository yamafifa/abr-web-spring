package dev.abr.web.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import dev.abr.web.es.EsClient;
import dev.abr.web.es.EsException;
import dev.abr.web.usecase.SearchRsdtEs;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.test.web.servlet.MockMvc;

/** Elasticsearch が使えないときの画面（DB も Elasticsearch も使わない） */
@WebMvcTest(EsRsdtController.class)
class EsRsdtErrorTest {

  @TestConfiguration
  static class Config {
    @Bean
    SearchRsdtEs searchRsdtEs() {
      var client = mock(EsClient.class);
      when(client.post(any(), any())).thenThrow(EsException.unreadable("時間切れ（10 秒）"));
      return new SearchRsdtEs(client);
    }
  }

  @Autowired MockMvc mvc;

  @Test
  void エラーの文を出し0件とは出さない() throws Exception {
    var res = mvc.perform(get("/es").queryParam("city", "千代田")).andReturn().getResponse();

    assertThat(res.getStatus()).isEqualTo(200);
    assertThat(res.getContentAsString())
        .contains("Elasticsearch の応答を読めませんでした: 時間切れ（10 秒）")
        .contains("value=\"千代田\"")
        .doesNotContain("該当する住居がありません", "</span> 件");
  }
}
