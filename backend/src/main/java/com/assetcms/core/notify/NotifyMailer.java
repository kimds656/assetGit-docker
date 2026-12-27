package com.assetcms.core.notify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 프로젝트 대표 메일 보내기. 메일 서버는 spring.mail.host(환경 변수 SPRING_MAIL_HOST 등)로 정한다.
 * 정하지 않았으면 보내지 않고 "메일 서버 미설정" 을 돌려준다(화면의 마지막 결과에 보임).
 */
@Component
public class NotifyMailer {
    private static final Logger log = LoggerFactory.getLogger(NotifyMailer.class);
    private final ObjectProvider<JavaMailSender> sender;
    private final String from;

    public NotifyMailer(ObjectProvider<JavaMailSender> sender, @Value("${asset-cms.mail.from:asset-cms@localhost}") String from) {
        this.sender = sender;
        this.from = from;
    }

    public boolean configured() {
        return sender.getIfAvailable() != null;
    }

    /** 보낸 결과 한 줄(성공·실패 이유). 예외를 밖으로 던지지 않는다(웹훅 처리를 막지 않음). */
    public String send(List<String> to, String subject, String text) {
        JavaMailSender s = sender.getIfAvailable();
        if (s == null) return "Mail server not configured (SPRING_MAIL_HOST)";
        if (to.isEmpty()) return "No recipients";
        try {
            SimpleMailMessage m = new SimpleMailMessage();
            m.setFrom(from);
            m.setTo(to.toArray(String[]::new));
            m.setSubject(subject.length() > 200 ? subject.substring(0, 200) : subject);
            m.setText(text);
            s.send(m);
            return "Sent (" + to.size() + " recipients)";
        } catch (Exception e) {
            log.warn("알림 메일 실패: {}", e.toString());
            String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            return "Failed: " + (msg.length() > 200 ? msg.substring(0, 200) : msg);
        }
    }
}
