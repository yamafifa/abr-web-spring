package dev.abr.web.es;

/** Elasticsearch に接続できない・エラーが返ったとき。notFound は 404（インデックスが無いなど） */
public class EsException extends RuntimeException {

  private final boolean notFound;

  public EsException(String message, boolean notFound) {
    super(message);
    this.notFound = notFound;
  }

  /** 応答は来たが、途中で止まった・JSON でない・形が違うとき */
  public static EsException unreadable(String reason) {
    return new EsException("Elasticsearch の応答を読めませんでした: " + reason, false);
  }

  public boolean notFound() {
    return notFound;
  }
}
