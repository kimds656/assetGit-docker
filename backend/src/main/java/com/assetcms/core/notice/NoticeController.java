package com.assetcms.core.notice;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** 형상관리 공지 목록(로그인한 사람 누구나 읽음). 쓰기는 서버(요청·웹훅)만. */
@RestController
@RequestMapping("/api/notices")
public class NoticeController {
    private final NoticeMapper mapper;

    public NoticeController(NoticeMapper mapper) { this.mapper = mapper; }

    @GetMapping
    public List<NoticeMapper.Row> list(@RequestParam(required = false) String systemId, @RequestParam(defaultValue = "50") int limit) {
        return mapper.list(systemId == null || systemId.isBlank() ? null : systemId, Math.max(1, Math.min(limit, 200)));
    }
}
