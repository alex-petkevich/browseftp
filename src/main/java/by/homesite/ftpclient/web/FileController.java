package by.homesite.ftpclient.web;

import by.homesite.ftpclient.generated.model.Conflict;
import by.homesite.ftpclient.generated.model.CreateDirRequest;
import by.homesite.ftpclient.generated.model.DeleteRequest;
import by.homesite.ftpclient.generated.model.DiskSpace;
import by.homesite.ftpclient.generated.model.FileItem;
import by.homesite.ftpclient.generated.model.ListResponse;
import by.homesite.ftpclient.generated.model.PreflightResponse;
import by.homesite.ftpclient.generated.model.RenameRequest;
import by.homesite.ftpclient.generated.model.RootResponse;
import by.homesite.ftpclient.generated.model.SaveTextRequest;
import by.homesite.ftpclient.generated.model.TransferRequest;
import by.homesite.ftpclient.generated.model.UploadResult;
import by.homesite.ftpclient.service.OverwritePolicy;
import by.homesite.ftpclient.service.StorageService;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/**
 * REST API exposing sandboxed file-management operations to the Angular UI.
 */
@RestController
@RequestMapping("/api/files")
public class FileController {

    private final StorageService storage;

    public FileController(StorageService storage) {
        this.storage = storage;
    }

    @GetMapping("/root")
    public RootResponse root() {
        return new RootResponse(storage.getRootDisplay());
    }

    /** Total / free / used bytes of the disk holding the given directory. */
    @GetMapping("/space")
    public DiskSpace space(@RequestParam(defaultValue = "") String path) {
        return storage.diskSpace(path);
    }

    @GetMapping("/list")
    public ListResponse list(@RequestParam(defaultValue = "") String path) {
        List<FileItem> items = storage.list(path);
        // Return the normalized, root-relative path (e.g. "a/../b" -> "b",
        // "/srv/ftpfiles/b" -> "b") so the UI always shows the canonical location.
        return new ListResponse(storage.relativize(storage.resolve(path)), items);
    }

    @PostMapping("/mkdir")
    public FileItem mkdir(@RequestBody CreateDirRequest request) {
        return storage.createDirectory(request.getParent(), request.getName());
    }

    /**
     * Uploads files from the browser into the directory {@code path}
     * (relative to the root). {@code overwrite} decides what happens when a
     * file with the same name exists (replace / rename / skip).
     */
    @PostMapping(path = "/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public UploadResult upload(@RequestParam(defaultValue = "") String path,
                               @RequestParam(required = false) String overwrite,
                               @RequestParam("files") List<MultipartFile> files) throws IOException {
        OverwritePolicy policy = OverwritePolicy.parse(overwrite);
        int stored = 0;
        for (MultipartFile f : files) {
            try (java.io.InputStream in = f.getInputStream()) {
                if (storage.storeUpload(path, f.getOriginalFilename(), in, policy) != null) {
                    stored++;
                }
            }
        }
        return new UploadResult(stored, files.size() - stored);
    }

    @PostMapping("/rename")
    public FileItem rename(@RequestBody RenameRequest request) {
        return storage.rename(request.getPath(), request.getNewName());
    }

    @PostMapping("/move")
    public ResponseEntity<Void> move(@RequestBody TransferRequest request) {
        storage.move(request.getPaths(), request.getDestination(), OverwritePolicy.parse(request.getOverwrite()));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/copy")
    public ResponseEntity<Void> copy(@RequestBody TransferRequest request) {
        storage.copy(request.getPaths(), request.getDestination(), OverwritePolicy.parse(request.getOverwrite()));
        return ResponseEntity.noContent().build();
    }

    /** Returns the list of items already present at {@code destination} for the given paths. */
    @PostMapping("/preflight")
    public PreflightResponse preflight(@RequestBody TransferRequest request) {
        List<Conflict> conflicts = storage.previewConflicts(request.getPaths(), request.getDestination());
        return new PreflightResponse(conflicts);
    }

    @PostMapping("/delete")
    public ResponseEntity<Void> delete(@RequestBody DeleteRequest request) {
        storage.delete(request.getPaths());
        return ResponseEntity.noContent().build();
    }

    /** Saves edited text into an existing file (used by the editor). */
    @PostMapping("/save")
    public FileItem save(@RequestBody SaveTextRequest request) {
        return storage.writeText(request.getPath(), request.getContent());
    }

    @GetMapping("/content")
    public Map<String, Object> content(@RequestParam String path) {
        return storage.readText(path);
    }

    @GetMapping("/raw")
    public ResponseEntity<byte[]> raw(@RequestParam String path) {
        StorageService.RawFile raw = storage.readBytes(path);
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(raw.contentType()))
                .header("Content-Disposition", "inline; filename=\"" + raw.name() + "\"")
                .body(raw.bytes());
    }

    /** Downloads a single file to the browser as an attachment (streamed). */
    @GetMapping("/download")
    public ResponseEntity<Resource> download(@RequestParam String path) throws IOException {
        Path file = storage.resolveForDownload(path);
        Resource resource = new FileSystemResource(file);
        String filename = file.getFileName().toString();
        ContentDisposition cd = ContentDisposition.attachment()
                .filename(filename, StandardCharsets.UTF_8).build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .contentType(MediaType.APPLICATION_OCTET_STREAM)
                .contentLength(Files.size(file))
                .body(resource);
    }

    /** Downloads several files/folders to the browser as a streamed ZIP archive. */
    @GetMapping("/download-zip")
    public ResponseEntity<StreamingResponseBody> downloadZip(@RequestParam List<String> paths) {
        StreamingResponseBody body = out -> storage.writeZip(paths, out);
        ContentDisposition cd = ContentDisposition.attachment().filename("download.zip").build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, cd.toString())
                .contentType(MediaType.parseMediaType("application/zip"))
                .body(body);
    }
}
