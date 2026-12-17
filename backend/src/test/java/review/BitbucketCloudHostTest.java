package review;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;

import java.io.IOException;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.Assert.*;

public class BitbucketCloudHostTest {

    private static final PrLink LINK = new PrLink("team", "repo", 1);

    private static JsonObject json(String text) {
        return JsonParser.parseString(text).getAsJsonObject();
    }

    private static List<PrThread> threads(String... comments) {
        return BitbucketCloudHost.parseThreads(Stream.of(comments).map(BitbucketCloudHostTest::json).toList());
    }

    @Test
    public void groupsNestedRepliesUnderTheFirstComment() {
        List<PrThread> threads = threads(
                "{id:3,parent:{id:2},created_on:'2026-01-03',content:{raw:'third'},user:{display_name:'C'}}",
                "{id:1,created_on:'2026-01-01',content:{raw:'first'},user:{display_name:'A'},"
                        + "inline:{path:'a/B.java',from:null,to:7},resolution:{type:'x'}}",
                "{id:2,parent:{id:1},created_on:'2026-01-02',content:{raw:'second'},user:null}",
                "{id:4,created_on:'2026-01-04',content:{raw:'general'},resolution:null}");
        assertEquals(2, threads.size());
        PrThread inline = threads.getFirst();
        assertEquals(new PrThread.Anchor("a/B.java", null, 7), inline.anchor());
        assertTrue(inline.resolved());
        assertEquals(List.of("first", "second", "third"), inline.comments().stream().map(PrComment::text).toList());
        assertNull(threads.getLast().anchor());
        assertFalse(threads.getLast().resolved());
    }

    @Test
    public void keepsRepliesOfDeletedCommentsOnly() {
        List<PrThread> threads = threads(
                "{id:1,deleted:true,inline:{path:'f',from:2}}",
                "{id:2,parent:{id:1},content:{raw:'reply'}}",
                "{id:3,deleted:true}");
        assertEquals(1, threads.size());
        assertEquals(1, threads.getFirst().id());
        assertEquals(new PrThread.Anchor("f", 2, null), threads.getFirst().anchor());
        assertEquals(1, threads.getFirst().comments().size());
    }

    @Test
    public void readsBranchesAndForks() throws IOException {
        String source = "source:{branch:{name:'feat/x'},commit:{hash:'abc1234'},repository:%s}";
        String rest = "{title:'T',state:'OPEN',destination:{branch:{name:'main'},commit:{hash:'def5678'}},merge_commit:null," + source + "}";
        PullRequest same = BitbucketCloudHost.parsePullRequest(LINK, json(rest.formatted("{full_name:'team/repo'}")));
        assertEquals("feat/x", same.sourceBranch());
        assertEquals("main", same.targetBranch());
        assertEquals("abc1234", same.headHash());
        assertEquals("def5678", same.targetHash());
        assertNull(same.mergeHash());
        assertFalse(same.isFromFork());
        assertTrue(BitbucketCloudHost.parsePullRequest(LINK, json(rest.formatted("{full_name:'me/repo'}"))).isFromFork());
        assertNull(BitbucketCloudHost.parsePullRequest(LINK, json(rest.formatted("null"))).sourceRepo());
    }

    @Test
    public void refusesCommitsThatAreNoHashes() {
        for (String hash : new String[]{"'--upload-pack=x'", "null", "'HEAD'"}) {
            assertThrows(IOException.class, () -> BitbucketCloudHost.parsePullRequest(LINK,
                    json("{source:{branch:{name:'a'},commit:{hash:" + hash + "}},"
                            + "destination:{branch:{name:'b'},commit:{hash:'def5678'}}}")));
        }
    }

    @Test
    public void writesAnchorsAndParents() {
        assertEquals(json("{content:{raw:'t'},inline:{path:'f',to:3}}"),
                BitbucketCloudHost.commentBody("t", new PrThread.Anchor("f", null, 3), null));
        assertEquals(json("{content:{raw:'t'},inline:{path:'f',from:3}}"),
                BitbucketCloudHost.commentBody("t", new PrThread.Anchor("f", 3, null), null));
        assertEquals("{\"content\":{\"raw\":\"t\"},\"parent\":{\"id\":9}}",
                BitbucketCloudHost.commentBody("t", null, 9L).toString());
    }
}
