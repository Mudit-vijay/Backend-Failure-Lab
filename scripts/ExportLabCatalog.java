import io.github.muditvijay.bfl.worker.LabDefinition;
import java.nio.file.Path;
import java.util.TreeMap;

/** Build-time public starter export. Validation and editable policy stay owned by the worker. */
public class ExportLabCatalog {
    public static void main(String[] args) throws Exception {
        var lab = LabDefinition.load(Path.of(args[0]));
        var json = new StringBuilder("{");
        json.append("\"id\":").append(quote(lab.id())).append(',');
        json.append("\"baseSha256\":").append(quote(lab.baseSha256())).append(',');
        json.append("\"configurationSha256\":").append(quote(lab.configurationSha256())).append(',');
        json.append("\"maxFileBytes\":").append(lab.limits().maxFileBytes()).append(',');
        json.append("\"maxSubmissionBytes\":").append(lab.limits().maxSubmissionBytes()).append(',');
        json.append("\"files\":[");
        boolean first = true;
        for (var file : new TreeMap<>(lab.baseFiles()).entrySet()) {
            if (!first) json.append(','); first = false;
            json.append("{\"path\":").append(quote(file.getKey()));
            json.append(",\"content\":").append(quote(file.getValue()));
            json.append(",\"editable\":").append(lab.editablePaths().contains(file.getKey())).append('}');
        }
        System.out.println(json.append("]}"));
    }
    private static String quote(String value) {
        var out = new StringBuilder("\"");
        for (char c : value.toCharArray()) {
            if (c == '"' || c == '\\') out.append('\\').append(c);
            else if (c < 32) out.append(String.format("\\u%04x", (int)c));
            else out.append(c);
        }
        return out.append('"').toString();
    }
}
