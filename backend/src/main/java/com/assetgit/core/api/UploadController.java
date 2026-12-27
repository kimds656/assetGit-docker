package com.assetgit.core.api;

import com.assetgit.core.audit.AuditService;
import com.assetgit.core.auth.CurrentUserService;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * SCM-111 파일 올리기(GitHub "Upload files")와 최초 원본 올리기.
 * multipart: files(여러 개), paths(파일마다 저장소 안 상대 경로, 폴더째 올릴 때), branch, newBranch, message, description, dir, extractZip, stripTop.
 */
@RestController
@RequestMapping("/api/repos/{owner}/{repo}")
public class UploadController {
    private final RepoUploadService service;
    private final CurrentUserService current;
    private final AuditService audit;

    public UploadController(RepoUploadService service, CurrentUserService current, AuditService audit) {
        this.service = service;
        this.current = current;
        this.audit = audit;
    }

    @PostMapping(path = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public RepoUploadService.Result upload(@PathVariable String owner, @PathVariable String repo,
                                           @RequestPart("files") List<MultipartFile> files,
                                           @RequestParam(required = false) List<String> paths,
                                           @RequestParam(required = false) String branch,
                                           @RequestParam(required = false) String newBranch,
                                           @RequestParam(required = false) String message,
                                           @RequestParam(required = false) String description,
                                           @RequestParam(required = false) String dir,
                                           @RequestParam(defaultValue = "false") boolean extractZip,
                                           @RequestParam(defaultValue = "true") boolean stripTop) {
        RepoNames.check(owner, repo);
        RepoUploadService.Result r = service.upload(current.gitea(), owner, repo, files, paths,
                new RepoUploadService.Options(branch, newBranch, message, description, dir, extractZip, stripTop));
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("branch", r.branch());
        detail.put("createdBranch", r.createdBranch());
        detail.put("initialCommit", r.initialCommit());
        detail.put("files", r.files());
        detail.put("unchanged", r.unchanged());
        detail.put("commits", r.commits());
        detail.put("uploaded", files.stream().map(MultipartFile::getOriginalFilename).limit(20).toList());
        if (r.zipSha256() != null) detail.put("zipSha256", r.zipSha256());
        audit.record(current.get().loginName(), r.initialCommit() ? "REPO_INITIAL_UPLOAD" : "REPO_UPLOAD", null,
                owner + "/" + repo + "@" + r.branch(), detail);
        return r;
    }
}
