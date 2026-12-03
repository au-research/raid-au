package au.org.raid.orcidupdater.support;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Just enough of an SMTP server to see how Jakarta Mail reports a mail server's replies: the
 * reply to RCPT TO and to the message can be set, and it can ask for and refuse a login.
 */
public final class FakeSmtpServer implements AutoCloseable {
    private final ServerSocket socket;
    private final Thread thread;
    private volatile String rcptReply = "250 2.1.5 OK";
    private volatile String dataReply = "250 2.0.0 Queued";
    private volatile boolean refuseLogin;
    private final AtomicInteger accepted = new AtomicInteger();
    private volatile String mailFrom;
    private volatile String lastMessage;

    public FakeSmtpServer() {
        try {
            socket = new ServerSocket(0, 5, InetAddress.getLoopbackAddress());
        } catch (final IOException e) {
            throw new UncheckedIOException(e);
        }
        thread = new Thread(this::serve, "fake-smtp");
        thread.setDaemon(true);
        thread.start();
    }

    public int port() {
        return socket.getLocalPort();
    }

    public FakeSmtpServer rcptReply(final String reply) {
        rcptReply = reply;
        return this;
    }

    public FakeSmtpServer dataReply(final String reply) {
        dataReply = reply;
        return this;
    }

    public FakeSmtpServer refuseLogin() {
        refuseLogin = true;
        return this;
    }

    /** Messages the server took. */
    public int accepted() {
        return accepted.get();
    }

    /** The envelope sender of the last MAIL FROM, e.g. "<bounces@example.org>". */
    public String mailFrom() {
        return mailFrom;
    }

    /** The last message taken, headers and body, as sent. */
    public String lastMessage() {
        return lastMessage;
    }

    private void serve() {
        while (!socket.isClosed()) {
            try (Socket client = socket.accept()) {
                client.setSoTimeout(30_000);
                converse(client);
            } catch (final IOException e) {
                // closed, or the client hung up
            }
        }
    }

    private void converse(final Socket client) throws IOException {
        final var in = new BufferedReader(new InputStreamReader(client.getInputStream(), StandardCharsets.US_ASCII));
        final var out = new OutputStreamWriter(client.getOutputStream(), StandardCharsets.US_ASCII);
        reply(out, "220 fake ESMTP");
        String line;
        while ((line = in.readLine()) != null) {
            final var command = line.length() >= 4 ? line.substring(0, 4).toUpperCase() : line.toUpperCase();
            switch (command) {
                case "EHLO" -> reply(out, refuseLogin ? "250-fake\r\n250 AUTH PLAIN LOGIN" : "250 fake");
                case "HELO" -> reply(out, "250 fake");
                case "AUTH" -> reply(out, "535 5.7.8 Authentication credentials invalid");
                case "MAIL" -> {
                    mailFrom = line.substring(line.indexOf(':') + 1).trim().split(" ")[0];
                    reply(out, "250 2.0.0 OK");
                }
                case "RSET", "NOOP" -> reply(out, "250 2.0.0 OK");
                case "RCPT" -> reply(out, rcptReply);
                case "DATA" -> {
                    reply(out, "354 End data with <CR><LF>.<CR><LF>");
                    final var message = new StringBuilder();
                    String data;
                    while ((data = in.readLine()) != null && !data.equals(".")) {
                        message.append(data).append('\n');
                    }
                    if (dataReply.startsWith("2")) {
                        lastMessage = message.toString();
                        accepted.incrementAndGet();
                    }
                    reply(out, dataReply);
                }
                case "QUIT" -> {
                    reply(out, "221 2.0.0 Bye");
                    return;
                }
                default -> reply(out, "502 5.5.2 Command not recognised");
            }
        }
    }

    private static void reply(final Writer out, final String reply) throws IOException {
        out.write(reply + "\r\n");
        out.flush();
    }

    @Override
    public void close() {
        try {
            socket.close();
        } catch (final IOException e) {
            // already closed
        }
    }
}
