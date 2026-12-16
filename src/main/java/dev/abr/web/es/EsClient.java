package dev.abr.web.es;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Elasticsearch の REST API を呼ぶ（専用のライブラリは入れず、Java 標準の HttpClient と、Spring Boot に入っている Jackson を使う）
 *
 * <p>接続先は application.properties の abr.es.url（abr-batch の compose.yaml の http://127.0.0.1:9200）
 */
@Component
public class EsClient {

  private final String url;
  private final ObjectMapper json;
  private final Duration timeout;
  private final HttpClient http =
      HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();

  @Autowired
  public EsClient(@Value("${abr.es.url}") String url, ObjectMapper json) {
    this(url, json, Duration.ofSeconds(10));
  }

  /**
   * @param timeout 1 回の問い合わせで、本文を読み終わるまで待つ時間
   */
  public EsClient(String url, ObjectMapper json, Duration timeout) {
    this.url = url.replaceAll("/+$", "");
    this.json = json;
    this.timeout = timeout;
  }

  public JsonNode post(String path, Object body) {
    return send(
        HttpRequest.newBuilder(URI.create(url + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body))),
        path);
  }

  public JsonNode get(String path) {
    return send(HttpRequest.newBuilder(URI.create(url + path)).GET(), path);
  }

  private JsonNode send(HttpRequest.Builder req, String path) {
    HttpResponse<String> res = exchange(req.build());
    if (res.statusCode() == 404) {
      throw new EsException("Elasticsearch が 404 を返しました（" + path + "）", true);
    }
    if (res.statusCode() >= 300) {
      String body = res.body();
      throw new EsException(
          "Elasticsearch が "
              + res.statusCode()
              + " を返しました: "
              + body.substring(0, Math.min(300, body.length())),
          false);
    }
    try {
      return json.readTree(res.body());
    } catch (JacksonException e) {
      throw EsException.unreadable("JSON ではありません（" + path + "）");
    }
  }

  /** 送って、本文を最後まで読む。HttpRequest の timeout はヘッダーが届くまでしか見ないので、使わずに全体の時間を見る */
  private HttpResponse<String> exchange(HttpRequest req) {
    // ヘッダーが届いたか（接続できないのか、応答の途中で切れたのかを、エラーの文で分ける）
    var responded = new AtomicBoolean();
    var future =
        http.sendAsync(
            req,
            info -> {
              responded.set(true);
              return HttpResponse.BodyHandlers.ofString().apply(info);
            });
    try {
      return future.get(timeout.toMillis(), TimeUnit.MILLISECONDS);
    } catch (ExecutionException e) {
      throw failure(responded.get(), e.getCause().toString());
    } catch (TimeoutException e) {
      throw failure(responded.get(), "時間切れ（" + timeout.toSeconds() + " 秒）");
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new EsException("Elasticsearch への問い合わせが中断されました", false);
    } finally {
      future.cancel(true); // 途中でやめたときは、接続を切る（終わっていれば何も起きない）
    }
  }

  private EsException failure(boolean responded, String reason) {
    return responded
        ? EsException.unreadable(reason)
        : new EsException("Elasticsearch に接続できません（" + url + "）: " + reason, false);
  }
}
