#!/usr/bin/perl
# 로그를 외부 AI나 공개 PR에 보내기 전에 개인정보·인증값을 가린다.
# 사용법: perl .github/scripts/mask-sensitive.pl < 입력 > 출력
#
# 가리는 것: JWT, Bearer 토큰, GitHub/AWS/Google 키, 이메일, 휴대폰 번호, IPv4,
#           password·secret·token·api key 값, URL의 code 파라미터(OAuth 인가 코드)
# 한계: 이름·주소처럼 형식이 없는 개인정보는 못 가린다.
use strict;
use warnings;

while (my $line = <STDIN>) {
    $line =~ s/eyJ[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+\.[A-Za-z0-9_-]+/<JWT>/g;
    $line =~ s/(Bearer\s+)[A-Za-z0-9._~+\/=-]+/$1<TOKEN>/gi;
    $line =~ s/\bgh[pousr]_[A-Za-z0-9]{20,}/<GH_TOKEN>/g;
    $line =~ s/\b(?:AKIA|ASIA)[0-9A-Z]{16}\b/<AWS_KEY>/g;
    $line =~ s/AIza[0-9A-Za-z_-]{35}/<API_KEY>/g;
    $line =~ s/[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/<EMAIL>/g;
    $line =~ s/(?<!\d)01[016789][- ]?\d{3,4}[- ]?\d{4}(?!\d)/<PHONE>/g;
    $line =~ s/(?<![\d.])(?:\d{1,3}\.){3}\d{1,3}(?![\d.])/<IP>/g;
    # key=값, key: 값, "key":"값", key="값" 모두 (accessToken 같은 camelCase 포함)
    $line =~ s/\b((?:password|passwd|secret|token|access_?token|refresh_?token|api[_-]?key|key)["']?\s*[=:]\s*["']?)[^\s&,"'}\]]+/$1<MASKED>/gi;
    $line =~ s/([?&]code=)[^&\s"']+/$1<MASKED>/g;
    print $line;
}
