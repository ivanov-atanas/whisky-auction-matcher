package auctionmatcher.notify;

import jakarta.activation.DataHandler;
import jakarta.mail.Authenticator;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.PasswordAuthentication;
import jakarta.mail.Session;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeBodyPart;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeMultipart;
import jakarta.mail.util.ByteArrayDataSource;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Sends the results by e-mail. Both files live in the working directory and are git-ignored:
 * <ul>
 *   <li>{@value #RECIPIENTS}: one address per line, {@code #} starts a comment;</li>
 *   <li>{@value #CONFIG}: {@code smtp.host}, {@code smtp.port}, {@code smtp.ssl} (implicit TLS, port 465) or
 *       {@code smtp.starttls} (port 587), {@code smtp.username}, {@code smtp.password}, {@code from}.</li>
 * </ul>
 */
public final class Mailer {
    public static final String RECIPIENTS = "email-recipients.txt";
    public static final String CONFIG = "mail.properties";

    private final Properties config;
    private final List<InternetAddress> recipients;

    private Mailer(Properties config, List<InternetAddress> recipients) {
        this.config = config;
        this.recipients = recipients;
    }

    /** Loads and checks the configuration; throws {@link IllegalStateException} naming what is missing. */
    public static Mailer load(Path dir) throws IOException {
        Path cfg = dir.resolve(CONFIG);
        Path rcp = dir.resolve(RECIPIENTS);
        if (!Files.exists(cfg)) {
            throw new IllegalStateException("e-mail not configured: " + cfg + " is missing");
        }
        Properties p = new Properties();
        try (Reader r = Files.newBufferedReader(cfg, StandardCharsets.UTF_8)) {
            p.load(r);
        }
        for (String key : List.of("smtp.host", "smtp.port", "smtp.username", "smtp.password", "from")) {
            if (p.getProperty(key, "").isBlank()) {
                throw new IllegalStateException("e-mail not configured: " + key + " is empty in " + cfg);
            }
        }
        return new Mailer(p, parseRecipients(Files.exists(rcp) ? Files.readString(rcp) : "", rcp.toString()));
    }

    public static List<InternetAddress> parseRecipients(String text, String source) {
        List<InternetAddress> out = new ArrayList<>();
        for (String line : text.lines().toList()) {
            String a = line.replaceFirst("#.*", "").trim();
            if (a.isEmpty()) {
                continue;
            }
            try {
                InternetAddress ia = new InternetAddress(a, true);
                out.add(ia);
            } catch (jakarta.mail.internet.AddressException e) {
                throw new IllegalStateException("invalid e-mail address '" + a + "' in " + source);
            }
        }
        if (out.isEmpty()) {
            throw new IllegalStateException("no e-mail recipients in " + source);
        }
        return List.copyOf(out);
    }

    public List<String> recipients() {
        return recipients.stream().map(InternetAddress::getAddress).toList();
    }

    /** Sends one message to every recipient, with the given files attached. */
    public void send(String subject, String body, List<Path> attachments) throws MessagingException, IOException {
        Properties props = new Properties();
        boolean ssl = Boolean.parseBoolean(config.getProperty("smtp.ssl", "false"));
        props.put("mail.smtp.host", config.getProperty("smtp.host"));
        props.put("mail.smtp.port", config.getProperty("smtp.port"));
        props.put("mail.smtp.auth", "true");
        props.put("mail.smtp.ssl.enable", String.valueOf(ssl));
        props.put("mail.smtp.starttls.enable", config.getProperty("smtp.starttls", String.valueOf(!ssl)));
        props.put("mail.smtp.starttls.required", config.getProperty("smtp.starttls", String.valueOf(!ssl)));
        props.put("mail.smtp.ssl.checkserveridentity", "true");
        props.put("mail.smtp.connectiontimeout", "30000");
        props.put("mail.smtp.timeout", "60000");
        props.put("mail.smtp.writetimeout", "60000");
        String user = config.getProperty("smtp.username");
        String pass = config.getProperty("smtp.password");
        Session session = Session.getInstance(props, new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                return new PasswordAuthentication(user, pass);
            }
        });
        MimeMessage msg = new MimeMessage(session);
        msg.setFrom(new InternetAddress(config.getProperty("from")));
        msg.setRecipients(Message.RecipientType.TO, recipients.toArray(InternetAddress[]::new));
        msg.setSubject(subject, "UTF-8");
        MimeMultipart mp = new MimeMultipart();
        MimeBodyPart text = new MimeBodyPart();
        text.setText(body, "UTF-8");
        mp.addBodyPart(text);
        for (Path f : attachments) {
            MimeBodyPart att = new MimeBodyPart();
            att.setDataHandler(new DataHandler(new ByteArrayDataSource(Files.readAllBytes(f), "text/csv")));
            att.setFileName(f.getFileName().toString());
            mp.addBodyPart(att);
        }
        msg.setContent(mp);
        Transport.send(msg);
    }
}
