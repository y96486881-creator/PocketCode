"""Same qualified package and class checks in Java, XML, JAR bytecode and DEX."""
import re

RULES = {
    'androidXReference': re.compile(rb'androidx[./]'),
    'materialReference': re.compile(rb'com[./]google[./]android[./]material\b|Theme[.]Material\b'),
    'androidLogReference': re.compile(rb'android[./]util[./]Log\b'),
}
