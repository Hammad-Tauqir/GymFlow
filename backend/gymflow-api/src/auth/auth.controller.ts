import {
  Body,
  Controller,
  Get,
  HttpCode,
  HttpStatus,
  Post,
} from '@nestjs/common';
import {
  ApiBearerAuth,
  ApiConflictResponse,
  ApiNoContentResponse,
  ApiOkResponse,
  ApiOperation,
  ApiTags,
  ApiTooManyRequestsResponse,
  ApiUnauthorizedResponse,
} from '@nestjs/swagger';
import { Throttle } from '@nestjs/throttler';
import {
  type AuthContext,
  CurrentAuth,
  Public,
} from '../authorization/auth-context.js';
import { ReqMeta, type RequestMeta } from '../common/http/request-meta.js';
import { AuthService } from './auth.service.js';
import {
  LoginDto,
  MeResponseDto,
  RefreshDto,
  TokenResponseDto,
} from './dto/auth.dto.js';

const MINUTE_MS = 60_000;
// Read at request time so limits come from validated env (and tests can tune them).
const envLimit = (name: string, fallback: number) => () =>
  Number(process.env[name] ?? fallback);

@ApiTags('auth')
@Controller('auth')
export class AuthController {
  constructor(private readonly auth: AuthService) {}

  @Public()
  @Post('login')
  @HttpCode(HttpStatus.OK)
  @Throttle({
    default: {
      limit: envLimit('RATE_LIMIT_LOGIN_PER_MINUTE', 10),
      ttl: MINUTE_MS,
    },
  })
  @ApiOperation({ summary: 'Sign in with email and password' })
  @ApiOkResponse({ type: TokenResponseDto })
  @ApiUnauthorizedResponse({ description: 'INVALID_CREDENTIALS' })
  @ApiConflictResponse({
    description: 'GYM_SELECTION_REQUIRED (details.gyms lists choices)',
  })
  @ApiTooManyRequestsResponse({ description: 'RATE_LIMITED' })
  login(
    @Body() dto: LoginDto,
    @ReqMeta() meta: RequestMeta,
  ): Promise<TokenResponseDto> {
    return this.auth.login(dto, meta);
  }

  @Public()
  @Post('refresh')
  @HttpCode(HttpStatus.OK)
  @Throttle({
    default: {
      limit: envLimit('RATE_LIMIT_REFRESH_PER_MINUTE', 30),
      ttl: MINUTE_MS,
    },
  })
  @ApiOperation({
    summary: 'Rotate a refresh token. The presented token becomes unusable.',
  })
  @ApiOkResponse({ type: TokenResponseDto })
  @ApiUnauthorizedResponse({
    description:
      'INVALID_REFRESH_TOKEN | REFRESH_TOKEN_EXPIRED | REFRESH_TOKEN_REUSED | SESSION_*',
  })
  refresh(
    @Body() dto: RefreshDto,
    @ReqMeta() meta: RequestMeta,
  ): Promise<TokenResponseDto> {
    return this.auth.refresh(dto.refreshToken, meta);
  }

  @Post('logout')
  @HttpCode(HttpStatus.NO_CONTENT)
  @ApiBearerAuth()
  @ApiOperation({
    summary: 'Revoke the current session and all of its refresh tokens',
  })
  @ApiNoContentResponse()
  async logout(
    @CurrentAuth() auth: AuthContext,
    @ReqMeta() meta: RequestMeta,
  ): Promise<void> {
    await this.auth.logout(auth, meta);
  }

  @Get('me')
  @ApiBearerAuth()
  @ApiOperation({
    summary: 'Current user, gym, role, permissions and accessible branches',
  })
  @ApiOkResponse({ type: MeResponseDto })
  me(@CurrentAuth() auth: AuthContext): Promise<MeResponseDto> {
    return this.auth.me(auth);
  }
}
