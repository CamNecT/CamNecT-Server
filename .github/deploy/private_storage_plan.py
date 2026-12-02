"""Render a local S3 policy or lifecycle proposal. Reads one file and writes only stdout."""
import argparse
import hashlib
import json
import re
import sys
from copy import deepcopy
from pathlib import Path


PRIVATE_PATHS = (
    "temp/*",
    "verification/*",
    "reports/*",
    "portfolio/*/assets/*",
    "community/posts/post-*/attachments/*",
    "activity/activities/activity-*/attachments/*",
)
CLOUDFRONT = "cloudfront.amazonaws.com"


def unique_keys(pairs):
    result = {}
    for key, value in pairs:
        if key in result:
            raise ValueError("duplicate JSON field")
        result[key] = value
    return result


def read_config(path):
    with path.open(encoding="utf-8-sig") as source:
        data = json.load(source, object_pairs_hook=unique_keys)
    if not isinstance(data, dict):
        raise ValueError("expected a JSON object")
    return data


def check_prefix(prefix):
    if not re.fullmatch(r"[A-Za-z0-9._-]+(?:/[A-Za-z0-9._-]+)*", prefix):
        raise ValueError("provide the literal app prefix without surrounding slashes or wildcards")
    if any(part in (".", "..") for part in prefix.split("/")):
        raise ValueError("ambiguous path segment in prefix")


def items(value):
    return value if isinstance(value, list) else [value]


def identifier(scope):
    return hashlib.sha256(scope.encode()).hexdigest()[:16]


def has_distribution_allow(statement, distribution, scope):
    principal = statement.get("Principal")
    if not isinstance(principal, dict) or CLOUDFRONT not in items(principal.get("Service")):
        return False
    condition = statement.get("Condition", {})
    equals = condition.get("StringEquals", {}) if isinstance(condition, dict) else {}
    if not isinstance(equals, dict):
        return False
    sources = [value for name, value in equals.items() if name.lower() == "aws:sourcearn"]
    return (statement.get("Effect") == "Allow" and "s3:GetObject" in items(statement.get("Action"))
            and scope + "/*" in items(statement.get("Resource"))
            and any(distribution in items(source) for source in sources))


def policy_plan(config, bucket, distribution, prefix, signed_portfolio_previews=False):
    check_prefix(prefix)
    if not re.fullmatch(r"arn:aws:s3:::[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]", bucket):
        raise ValueError("expected a standard S3 bucket ARN")
    if not re.fullmatch(r"arn:aws:cloudfront::[0-9]{12}:distribution/[A-Z0-9]+", distribution):
        raise ValueError("expected a standard CloudFront distribution ARN")
    if isinstance(config.get("Policy"), str):
        config = json.loads(config["Policy"], object_pairs_hook=unique_keys)
    if not isinstance(config, dict) or "Statement" not in config:
        raise ValueError("missing existing bucket policy statements")
    result = deepcopy(config)
    statements = items(result["Statement"])
    if not all(isinstance(statement, dict) for statement in statements):
        raise ValueError("invalid bucket policy statement")
    scope = f"{bucket}/{prefix}"
    if not any(has_distribution_allow(s, distribution, scope) for s in statements):
        raise ValueError("no matching OAC allow for this bucket prefix and distribution")
    deny = {
        "Sid": "DenyPrivateObjectsViaCloudFront" + identifier(scope + "|" + distribution),
        "Effect": "Deny",
        "Principal": {"Service": CLOUDFRONT},
        "Action": ["s3:GetObject", "s3:GetObjectVersion"],
        "Resource": [f"{scope}/{path}" for path in PRIVATE_PATHS],
        "Condition": {"StringEquals": {"AWS:SourceArn": distribution}},
    }
    proposals = [deny]
    if signed_portfolio_previews:
        previews = dict(deny, Sid="DenyPortfolioPreviewsViaCloudFront" + identifier(scope + "|" + distribution),
                        Resource=[scope + "/portfolio/user-*/portfolio-*/thumbnail/*"])
        proposals.append(previews)
    for addition in proposals:
        managed = [s for s in statements if s.get("Sid") == addition["Sid"]]
        if managed and managed != [addition]:
            raise ValueError("managed Sid already has different or duplicated content")
        if not managed:
            statements = statements + [addition]
            result["Statement"] = statements
    return result


def simple_prefix(rule):
    if "Filter" not in rule:
        return rule.get("Prefix")
    filters = rule["Filter"]
    return filters.get("Prefix") if isinstance(filters, dict) and set(filters) == {"Prefix"} else None


def lifecycle_plan(config, prefix, source_id):
    check_prefix(prefix)
    result = deepcopy(config)
    rules = result.get("Rules")
    if not isinstance(rules, list) or not all(isinstance(rule, dict) for rule in rules):
        raise ValueError("missing existing lifecycle rules")
    sources = [r for r in rules if r.get("ID") == source_id]
    if (len(sources) != 1 or sources[0].get("Status") != "Enabled"
            or simple_prefix(sources[0]) != "temp/" or sources[0].get("Expiration") != {"Days": 1}):
        raise ValueError("expected the existing enabled one-day temp/ expiration rule")
    target = prefix + "/temp/"
    rule_id = "ExpirePrivateUploadTemp" + identifier(target)
    addition = {"ID": rule_id, "Status": "Enabled", "Filter": {"Prefix": target}, "Expiration": {"Days": 1}}
    managed = [r for r in rules if r.get("ID") == rule_id]
    if managed and managed != [addition]:
        raise ValueError("managed lifecycle ID already has different or duplicated content")
    existing = [r for r in rules if simple_prefix(r) == target]
    if existing:
        if len(existing) != 1 or existing[0].get("Status") != "Enabled" or existing[0].get("Expiration") != {"Days": 1}:
            raise ValueError("conflicting expiration on intended temp prefix")
        return result
    if len(rules) >= 1000:
        raise ValueError("S3 lifecycle rule limit exceeded")
    rules.append(addition)
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    modes = parser.add_subparsers(dest="mode", required=True)
    policy = modes.add_parser("policy")
    policy.add_argument("--bucket-arn", required=True)
    policy.add_argument("--distribution-arn", required=True)
    policy.add_argument("--signed-portfolio-previews", action="store_true",
                        help="include user portfolio previews after the signed-URL release")
    lifecycle = modes.add_parser("lifecycle")
    lifecycle.add_argument("--source-rule-id", required=True)
    for mode in (policy, lifecycle):
        mode.add_argument("--existing", type=Path, required=True)
        mode.add_argument("--prefix", required=True)
    args = parser.parse_args()
    try:
        config = read_config(args.existing)
        if args.mode == "policy":
            proposal = policy_plan(config, args.bucket_arn, args.distribution_arn, args.prefix, args.signed_portfolio_previews)
        else:
            proposal = lifecycle_plan(config, args.prefix, args.source_rule_id)
    except (ValueError, OSError) as error:
        parser.exit(2, f"Could not prepare proposal: {error}\n")
    json.dump(proposal, sys.stdout, indent=2, ensure_ascii=False)
    print()


if __name__ == "__main__":
    main()
