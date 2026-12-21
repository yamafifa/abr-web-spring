package dev.abr.web.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** 戻り先のチェックと、一覧の URL の組み立て（DB も Spring も使わない） */
class RsdtControllerUrlTest {

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/",
        "/?city=x&page=2",
        "/es?town=%E4%B8%8A%E5%8C%97%E6%B2%A2&per=30&after=131016_0001001_006_001_",
        "/?city=//x",
        "/?city=/../x",
        "/?city=a%2Bb",
        "/?city=100%25",
        "/a.b/..c"
      })
  void サイトの中のパスはそのまま(String back) {
    assertThat(RsdtController.safeBack(back)).isEqualTo(back);
  }

  /** ブラウザは「{」「\」をクエリにそのまま残し、Tomcat はそれを 400 で断るので、エンコードしておく */
  @ParameterizedTest
  @CsvSource({
    "/?city=a\\b, /?city=a%5Cb",
    "/?city={x}, /?city=%7Bx%7D",
    "/?city=[x], /?city=%5Bx%5D",
    "/?city=世田谷, /?city=%E4%B8%96%E7%94%B0%E8%B0%B7",
    "/?city=𠮷 a, /?city=%F0%A0%AE%B7%20a",
  })
  void URLにそのまま書けない文字はエンコードする(String back, String expected) {
    assertThat(RsdtController.safeBack(back)).isEqualTo(expected);
  }

  /** ブラウザは「\」を「/」と読み、タブと改行を読み飛ばし、「/./」「/x/../」を縮める */
  @ParameterizedTest
  @NullSource
  @ValueSource(
      strings = {
        "",
        "x",
        "https://evil.example",
        "javascript:alert(1)",
        "//evil.example",
        "/\\evil.example",
        "/\t/evil.example",
        "/\n/evil.example",
        "/\r\\evil.example",
        "\t//evil.example",
        " //evil.example",
        "/.//evil.example",
        "/x/..//evil.example",
        "/x/..\\\\evil.example",
        "/x\\..\\\\evil.example",
        "/%2e//evil.example",
        "/x/%2e%2e//evil.example",
        "/x/%2E.//evil.example",
        "/..//evil.example",
        "//localhost/x",
        "/\\localhost/x",
        "//",
        "/\\",
        "/..",
        "/?city=a\r\nSet-Cookie: x=1"
      })
  void 外のサイトと読まれる書き方やおかしな値は一覧にする(String back) {
    assertThat(RsdtController.safeBack(back)).isEqualTo("/");
  }

  @Test
  void とても長い戻り先でも例外にならない() {
    assertThat(RsdtController.safeBack("/a".repeat(100_000))).hasSize(200_000);
    assertThat(RsdtController.safeBack("/a".repeat(100_000) + "/..//x")).isEqualTo("/");
  }

  @Test
  void 検索条件の記号はエンコードする() {
    Map<String, String> params = new LinkedHashMap<>();
    params.put("city", "a+b");
    params.put("town", "{x}");
    params.put("chome", "a&b=c %#");

    String query = "?city=a%2Bb&town=%7Bx%7D&chome=a%26b%3Dc%20%25%23";
    assertThat(RsdtController.indexUrl(params)).isEqualTo("/" + query);
    assertThat(EsRsdtController.esUrl(params)).isEqualTo("/es" + query);
  }

  @Test
  void 検索条件が無ければパスだけ() {
    assertThat(RsdtController.indexUrl(Map.of())).isEqualTo("/");
    assertThat(EsRsdtController.esUrl(Map.of())).isEqualTo("/es");
  }
}
