package dev.abr.web.usecase;

import static org.assertj.core.api.Assertions.assertThat;

import dev.abr.web.es.EsClient;
import dev.abr.web.search.RsdtSearchCriteria;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

/** Elasticsearch の応答がおかしいとき（本物の代わりに、決めた応答を順に返すだけのサーバーを使う） */
@Timeout(20)
class SearchRsdtEsBrokenResponseTest {

  private static final String UNREADABLE = "Elasticsearch の応答を読めませんでした: ";

  private static final String HIT =
      """
      {"_index":"rsdt_20261121-215617","_source":{"key":"131016_0001001_006_001_",\
      "lg_code":"131016","machiaza_id":"0001001","blk_id":"006","rsdt_id":"001","rsdt2_id":"",\
      "city":"千代田区","efct_date":"1947-04-17"}}\
      """;

  private static final String ZERO = "{\"hits\":{\"total\":{\"value\":0},\"hits\":[]}}";

  private String after;
  private ServerSocket server;
  private final Queue<String> responses = new ArrayDeque<>();

  /** 応答を途中で止めているあいだ、接続を開いたままにする。クライアントが切ったら 0 になる */
  private final CountDownLatch disconnected = new CountDownLatch(1);

  @BeforeEach
  void start() throws IOException {
    server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
    Thread.ofVirtual().start(this::serve);
  }

  @AfterEach
  void stop() throws IOException {
    server.close();
  }

  private void serve() {
    while (!server.isClosed()) {
      try (Socket s = server.accept()) {
        readRequest(s);
        String res = responses.remove();
        boolean stall = res.endsWith("<止まる>");
        s.getOutputStream().write(res.replace("<止まる>", "").getBytes(StandardCharsets.UTF_8));
        s.getOutputStream().flush();
        if (stall) {
          while (s.getInputStream().read() != -1) {
            // クライアントが接続を切るまで待つ
          }
          disconnected.countDown();
        }
      } catch (IOException e) {
        // 接続が切れただけ。次の接続を待つ
        disconnected.countDown();
      }
    }
  }

  /** ヘッダーと Content-Length の分の本文を読む */
  private static void readRequest(Socket s) throws IOException {
    var head = new StringBuilder();
    while (head.indexOf("\r\n\r\n") < 0) {
      int b = s.getInputStream().read();
      if (b < 0) {
        throw new IOException("リクエストが途中で切れた");
      }
      head.append((char) b);
    }
    for (String line : head.toString().split("\r\n")) {
      if (line.toLowerCase().startsWith("content-length:")) {
        s.getInputStream().readNBytes(Integer.parseInt(line.substring(15).trim()));
      }
    }
  }

  private static String ok(String body) {
    return "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nConnection: close\r\nContent-Length: "
        + body.getBytes(StandardCharsets.UTF_8).length
        + "\r\n\r\n"
        + body;
  }

  private static String hits(String total, String hit) {
    return "{\"hits\":{\"total\":{\"value\":" + total + "},\"hits\":[" + hit + "]}}";
  }

  private SearchRsdtEsResult search(Duration timeout, String... res) {
    responses.addAll(List.of(res));
    var client =
        new EsClient(
            "http://127.0.0.1:" + server.getLocalPort(), JsonMapper.builder().build(), timeout);
    return new SearchRsdtEs(client).call(RsdtSearchCriteria.EMPTY, 15, after, null, false);
  }

  private SearchRsdtEsResult search(String... res) {
    return search(Duration.ofSeconds(10), res);
  }

  private static void assertUnreadable(SearchRsdtEsResult r) {
    assertThat(r.error()).startsWith(UNREADABLE);
    assertThat(r.rows()).isEmpty();
  }

  @Test
  void 正しい応答なら結果を返す() {
    var r = search(ok(hits("1", HIT)), ok("{\"count\":0}"));

    assertThat(r.error()).isNull();
    assertThat(r.total()).isEqualTo(1);
    assertThat(r.rows().getFirst().routeId()).isEqualTo("131016_0001001_006_001_");
    assertThat(r.builtAt()).isEqualTo("2026-11-21 21:56:17");
  }

  @Test
  void 件数が0の正しい応答ならエラーにしない() {
    var r = search(ok(ZERO), ok("{\"rsdt_20261121-215617\":{\"aliases\":{\"rsdt\":{}}}}"));

    assertThat(r.error()).isNull();
    assertThat(r.total()).isZero();
    assertThat(r.builtAt()).isEqualTo("2026-11-21 21:56:17");
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n{\"hits\":<止まる>",
        "HTTP/1.1 500 Internal Server Error\r\nContent-Length: 100\r\n\r\n{<止まる>",
        "HTTP/1.1 200 OK\r\n<止まる>",
        "<止まる>"
      })
  void 応答が途中で止まったら時間切れにして接続を切る(String res) throws InterruptedException {
    long start = System.nanoTime();

    var r = search(Duration.ofSeconds(1), res);

    assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));
    assertThat(r.error()).contains("時間切れ");
    assertThat(disconnected.await(5, TimeUnit.SECONDS)).as("接続を切った").isTrue();
  }

  @Test
  void 応答が途中で切れたらエラーの文を返す() {
    var r = search("HTTP/1.1 200 OK\r\nContent-Length: 100\r\n\r\n{\"hits\":");

    assertUnreadable(r);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "",
        "<html>Bad Gateway</html>",
        "{\"hits\":",
        "null",
        "[]",
        "{}",
        "\"x\"",
        "{\"hits\":null}",
        "{\"hits\":{\"hits\":[]}}",
        "{\"hits\":{\"total\":{\"value\":\"1\"},\"hits\":[]}}",
        "{\"hits\":{\"total\":{\"value\":1},\"hits\":{}}}",
        "{\"hits\":{\"total\":{\"value\":1},\"hits\":[null]}}",
        "{\"hits\":{\"total\":{\"value\":1},\"hits\":[{\"_index\":\"rsdt_1\",\"_source\":{}}]}}"
      })
  void 検索の応答がJSONでないか形が違えばエラーの文を返す(String body) {
    assertUnreadable(search(ok(body)));
  }

  @Test
  void 件数があるのに行が空ならエラーの文を返す() {
    assertUnreadable(search(ok(hits("1", ""))));
  }

  @Test
  void 次へのキーより後ろに行が無ければ最後の1ページを出す() {
    after = "999999_9999999_999_999_";

    var r = search(ok(hits("1", "")), ok(hits("1", HIT)), ok("{\"count\":0}"));

    assertThat(r.error()).isNull();
    assertThat(r.rows()).hasSize(1);
    assertThat(r.from()).isEqualTo(1);
    assertThat(r.nextKey()).isNull();
  }

  @Test
  void 最後の1ページを取り直しても空ならエラーの文を返す() {
    after = "999999_9999999_999_999_";

    assertUnreadable(search(ok(hits("1", "")), ok(hits("1", ""))));
  }

  @Test
  void 日付が読めなければエラーの文を返す() {
    assertUnreadable(search(ok(hits("1", HIT.replace("1947-04-17", "昔"))), ok("{\"count\":0}")));
  }

  @ParameterizedTest
  @ValueSource(strings = {"null", "{}", "{\"count\":\"0\"}", "x"})
  void 件数の応答の形が違えばエラーの文を返す(String body) {
    assertUnreadable(search(ok(hits("1", HIT)), ok(body)));
  }

  @ParameterizedTest
  @ValueSource(strings = {"null", "{}", "[]", "x"})
  void インデックスの名前の応答の形が違えばエラーの文を返す(String body) {
    assertUnreadable(search(ok(ZERO), ok(body)));
  }

  @Test
  void インデックスが無いときの文は変えない() {
    var r = search("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");

    assertThat(r.error()).contains("npm run es:index を実行してください");
  }
}
