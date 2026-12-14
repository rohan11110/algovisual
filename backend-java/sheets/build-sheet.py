#!/usr/bin/env python3
"""Builds a problem sheet from its source list.

The source names problems by LeetCode slug. This script asks LeetCode's public GraphQL endpoint for
each problem's number, title, difficulty, topics, Java starter code and first example input, and
writes the sheet the API serves. Problem statements are never copied: the app links to LeetCode.

    python3 sheets/build-sheet.py sheets/core.source.json api/src/main/resources/sheets/core.json

Responses are cached in sheets/.cache, so a re-run only asks for new problems.
"""
import json
import os
import sys
import time
import urllib.request

QUERY = """query q($slug: String!) {
  question(titleSlug: $slug) {
    questionFrontendId title titleSlug difficulty isPaidOnly
    topicTags { name }
    codeSnippets { langSlug code }
    exampleTestcaseList
  }
}"""


def fetch(slug, cache_dir):
    path = os.path.join(cache_dir, slug + ".json")
    if os.path.exists(path):
        with open(path) as f:
            return json.load(f)
    body = json.dumps({"query": QUERY, "variables": {"slug": slug}}).encode()
    req = urllib.request.Request("https://leetcode.com/graphql", data=body, headers={
        "Content-Type": "application/json",
        "Referer": "https://leetcode.com/problems/" + slug + "/",
        "User-Agent": "AlgoTrack sheet builder",
    })
    with urllib.request.urlopen(req, timeout=20) as res:
        data = json.load(res)
    time.sleep(0.8)  # be polite
    q = data.get("data", {}).get("question")
    if q is None:
        raise SystemExit(f"LeetCode has no problem {slug!r}: {data.get('errors')}")
    os.makedirs(cache_dir, exist_ok=True)
    with open(path, "w") as f:
        json.dump(q, f)
    return q


def main(src, out):
    with open(src) as f:
        sheet = json.load(f)
    cache_dir = os.path.join(os.path.dirname(os.path.abspath(src)), ".cache")
    seen = set()
    sections = []
    for section in sheet["sections"]:
        problems = []
        for slug in section["problems"]:
            if slug in seen:
                raise SystemExit(f"{slug} is listed twice")
            seen.add(slug)
            q = fetch(slug, cache_dir)
            if q["isPaidOnly"]:
                raise SystemExit(f"{slug} is a premium problem; pick a free one")
            java = next((s["code"] for s in q["codeSnippets"] or [] if s["langSlug"] == "java"), None)
            if java is None:
                raise SystemExit(f"{slug} has no Java template")
            examples = q["exampleTestcaseList"] or []
            problems.append({
                "slug": q["titleSlug"],
                "number": int(q["questionFrontendId"]),
                "title": q["title"],
                "difficulty": q["difficulty"],
                "topics": [t["name"] for t in q["topicTags"]],
                "template": java,
                "exampleInput": examples[0] if examples else "",
            })
            print(f"  {q['questionFrontendId']:>5} {q['difficulty']:<6} {q['title']}")
        sections.append({"title": section["title"], "problems": problems})
    result = {k: sheet[k] for k in ("id", "title", "description")}
    result["sections"] = sections
    os.makedirs(os.path.dirname(out), exist_ok=True)
    with open(out, "w") as f:
        json.dump(result, f, indent=1, ensure_ascii=False)
        f.write("\n")
    print(f"{len(seen)} problems in {len(sections)} sections -> {out}")


if __name__ == "__main__":
    if len(sys.argv) != 3:
        raise SystemExit(__doc__)
    main(sys.argv[1], sys.argv[2])
